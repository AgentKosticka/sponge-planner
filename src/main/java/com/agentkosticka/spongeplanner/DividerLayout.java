package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Compare floor-to-surface wall grids, then replay the winning route in the original basin. */
final class DividerLayout {
    private static final Direction[] SIDES=Direction.values();
    private static final Drainage.Cell SOLID=new Drainage.Cell(false,false,0,true,0);
    private record Cuts(Set<Integer> x,Set<Integer> z,int cost) {}
    private record Layout(Set<BlockPos> wall,List<BlockPos> sites) {}
    private record Shape(Set<BlockPos> water,Set<BlockPos> targets) {}
    private final Map<BlockPos,DrainRoute.Spot> spots=new HashMap<>();
    private final Map<Shape,List<BlockPos>> cache=new HashMap<>();
    private final DrainRoute.Budget budget=new DrainRoute.Budget();
    private final Drainage.Data data;
    private final Vec3 eye;

    private DividerLayout(List<DrainRoute.Spot> placements,Drainage.Data data,Vec3 eye){
        for(var s:placements)spots.put(s.pos(),s);
        this.data=data;this.eye=eye;
    }

    static DrainRoute.Divider find(WaterSurvey.MapView map,List<DrainRoute.Spot> spots,Drainage.Data data,Vec3 eye){
        return new DividerLayout(spots,data,eye).search(map,false);
    }

    private static void check(){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
    }

    // Distribute the spare columns between the sections instead of leaving a thin strip.
    private static List<Set<Integer>> cuts(IntSummaryStatistics bounds){
        var options=new ArrayList<Set<Integer>>();
        int span=bounds.getMax()-bounds.getMin()+1;
        options.add(Set.of());
        for(int parts=2;parts<=Math.min(16,(span+1)/2);parts++){
            int water=span-parts+1;
            if(water>parts*6)continue;
            var planes=new HashSet<Integer>();
            for(int i=1;i<parts;i++)planes.add(bounds.getMin()+i*water/parts+i-1);
            options.add(planes);
            // Put a short remainder against the rim to keep the middle
            // sections uniform when the pool width is not divisible.
            int width=(water+parts-1)/parts;
            if(water>(parts-1)*width){
                var edge=new HashSet<Integer>();
                for(int i=1;i<parts;i++)edge.add(bounds.getMin()+i*(width+1)-1);
                if(!edge.equals(planes))options.add(edge);
            }
        }
        options.sort(Comparator.comparingDouble(s->Math.abs((span+1.0)/(s.size()+1)-4)));
        return options;
    }

    static DrainRoute.Divider existing(WaterSurvey.MapView map,List<DrainRoute.Spot> spots,Drainage.Data data,Vec3 eye){
        return new DividerLayout(spots,data,eye).search(map,true);
    }

    private DrainRoute.Divider search(WaterSurvey.MapView map,boolean existing){
        var water=map.water();
        var xs=cuts(water.stream().mapToInt(BlockPos::getX).summaryStatistics());
        var zs=cuts(water.stream().mapToInt(BlockPos::getZ).summaryStatistics());
        var layouts=new ArrayList<Layout>();
        var grids=new ArrayList<Cuts>();
        if(existing)grids.add(new Cuts(Set.of(),Set.of(),0));
        else for(var x:xs)for(var z:zs){
            int cost=0;
            for(var p:water)if(x.contains(p.getX())||z.contains(p.getZ()))cost++;
            if(cost>0 && cost*2<=water.size())grids.add(new Cuts(x,z,cost));
        }
        grids.sort(Comparator.comparingInt(Cuts::cost));
        for(var grid:grids){
            check();
            var x=grid.x;var z=grid.z;
            if(!layouts.isEmpty() && grid.cost>layouts.getFirst().wall.size())break;
            if(budget.exhausted())break;
            var wall=new HashSet<BlockPos>();
            for(var p:water)if(x.contains(p.getX())||z.contains(p.getZ()))wall.add(p);
            if(wall.size()*2>water.size()
                    ||wall.stream().anyMatch(p->map.cell(p)!=SpongeSearch.Cell.OPEN_WATER && map.cell(p)!=SpongeSearch.Cell.THIN_FLOW))continue;
            var todo=new HashSet<>(water);todo.removeAll(wall);
            var sections=new ArrayList<Set<BlockPos>>();
            while(!todo.isEmpty()){
                var q=new ArrayDeque<BlockPos>();var part=new HashSet<BlockPos>();
                var start=todo.iterator().next();todo.remove(start);q.add(start);
                while(!q.isEmpty()){
                    var p=q.remove();part.add(p);
                    for(var d:SIDES){var n=p.relative(d);if(todo.remove(n))q.add(n);}
                }
                sections.add(part);
            }
            if(!todo.isEmpty() || sections.size()<2)continue;
            sections.sort(Comparator.comparingInt((Set<BlockPos> s)->s.size()).reversed());
            var routes=new ArrayList<List<BlockPos>>();
            for(var part:sections){
                if(budget.exhausted() || part.size()>1152)break;
                var route=section(part,wall);
                if(route.isEmpty())break;
                routes.add(route);
            }
            if(routes.size()!=sections.size())continue;
            var ordered=new ArrayList<BlockPos>();
            while(!routes.isEmpty()){
                var cursor=ordered.isEmpty()?eye:Vec3.atCenterOf(ordered.getLast());
                var next=Collections.min(routes,Comparator.comparingDouble(r->Vec3.atCenterOf(r.getFirst()).distanceToSqr(cursor)));
                ordered.addAll(next);routes.remove(next);
            }
            layouts.add(new Layout(wall,ordered));
        }
        if(Boolean.getBoolean("sponge.traceRoute"))System.out.println("GRID alternatives="+layouts.size()+" candidates="+spots.size()+" work="+budget.work);
        layouts.sort(Comparator.comparingInt((Layout l)->l.wall.size()).thenComparingInt(l->l.sites.size()));
        for(var layout:layouts){
            check();
            var wet=new HashSet<>(water);wet.removeAll(layout.wall);
            var state=WaterSettlement.initial(data,wet,layout.wall);
            var steps=new ArrayList<DrainRoute.Step>();
            var replay=new DrainRoute.Budget();
            for(var p:layout.sites){
                var result=DrainRoute.simulate(state,spots.get(p),data.renewal(),replay);
                if(result==null || replay.exhausted())break;
                steps.add(result.step());state=result.state();
            }
            if(state.pocketWater().isEmpty() && !steps.isEmpty())
                return new DrainRoute.Divider(false,0,Set.copyOf(layout.wall),List.copyOf(steps));
        }
        return null;
    }

    private List<BlockPos> section(Set<BlockPos> part,Set<BlockPos> wall){
        int x=part.stream().mapToInt(BlockPos::getX).min().orElseThrow();
        int y=part.stream().mapToInt(BlockPos::getY).min().orElseThrow();
        int z=part.stream().mapToInt(BlockPos::getZ).min().orElseThrow();
        var base=new BlockPos(x,y,z);
        var water=new HashSet<BlockPos>();var targets=new HashSet<BlockPos>();
        for(var p:part){
            water.add(p.subtract(base));
            var s=spots.get(p);
            if(s!=null && !wall.contains(s.support()))targets.add(p.subtract(base));
        }
        if(targets.isEmpty())return List.of();
        var key=new Shape(water,targets);
        // Translation is a search shortcut. Every chosen site is checked again
        // against the real terrain, fluid levels and neighbouring sections.
        var local=cache.computeIfAbsent(key,shape->{
            var plan=solve(shape,10);
            if(!plan.isEmpty() && shape.water.size()>=650 && !budget.exhausted()){
                var alternate=solve(shape,36);
                if(!alternate.isEmpty() && (plan.isEmpty() || alternate.size()<plan.size()))plan=alternate;
            }
            return plan;
        });
        return local.stream().map(base::offset).toList();
    }

    private static double travel(List<BlockPos> path,BlockPos next){
        return path.isEmpty()?0:Math.sqrt(path.getLast().distSqr(next))*2;
    }

    private static double quality(DrainRoute.Evaluated e){
        return e.state().pocketWater().isEmpty()?1e6:e.step().durable()*2+e.step().sources()+e.step().spot().pos().getY()*3;
    }

    private List<BlockPos> solve(Shape shape,int samples){
        var cells=new HashMap<BlockPos,Drainage.Cell>();
        var source=new Drainage.Cell(true,false,8,false,63);
        var air=new Drainage.Cell(false,false,0,false,63);
        for(var p:shape.water){
            cells.put(p,source);
            for(var d:SIDES)cells.putIfAbsent(p.relative(d),d==Direction.UP?air:SOLID);
        }
        var state=WaterSettlement.initial(new Drainage.Data(cells,data.renewal()),shape.water,Set.of());
        var result=new ArrayList<BlockPos>();
        while(!state.pocketWater().isEmpty() && result.size()<32 && !budget.exhausted()){
            check();
            var wet=state.pocketWater();
            var xx=wet.stream().mapToInt(BlockPos::getX).summaryStatistics();
            var zz=wet.stream().mapToInt(BlockPos::getZ).summaryStatistics();
            int top=wet.stream().mapToInt(BlockPos::getY).max().orElseThrow();
            var sites=shape.targets.stream().filter(wet::contains)
                    .sorted(Comparator.comparingDouble((BlockPos p)->Math.abs(p.getX()-xx.getAverage())
                            +Math.abs(p.getZ()-zz.getAverage())+.65*Math.abs(p.getY()-top+3))
                            .thenComparingLong(BlockPos::asLong)).toList();
            var sample=new LinkedHashSet<BlockPos>();var levels=new HashSet<Integer>();
            for(var p:sites)if(levels.add(p.getY()))sample.add(p);
            for(int i=0;i<sites.size();i+=Math.max(1,sites.size()/samples))sample.add(sites.get(i));
            DrainRoute.Evaluated best=null;
            for(var p:sample){
                if(budget.exhausted())break;
                var candidate=DrainRoute.simulate(state,new DrainRoute.Spot(p,p,false),data.renewal(),budget);
                if(candidate==null)continue;
                if(best==null || quality(candidate)-travel(result,p)>quality(best)-travel(result,best.step().spot().pos()))best=candidate;
                if(best.state().pocketWater().isEmpty())break;
            }
            if(best==null)return List.of();
            result.add(best.step().spot().pos());state=best.state();
        }
        return state.pocketWater().isEmpty()?List.copyOf(result):List.of();
    }
}
