package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** Plans routes from a survey snapshot. */
final class DrainRoute {
    static final int MAX_SPOTS = 192, MAX_STEPS = 96;
    static final Direction[] SIDES = Direction.values();

    record Spot(BlockPos pos, BlockPos support, Vec3 hit, boolean inReach) {
        // Open water is its own click target.
        boolean midair() { return pos.equals(support); }
        Spot(BlockPos pos, BlockPos support, boolean inReach) {
            this(pos,support,Vec3.atCenterOf(support).lerp(Vec3.atCenterOf(pos),.5),inReach);
        }
    }
    record Step(Spot spot,SpongeSearch.Plan drain,int removed,int sources,Set<BlockPos> settling,boolean refill,boolean renewalRisk,
                Set<BlockPos> refillCells,Set<BlockPos> renewedCells,Map<BlockPos,Integer> expectedWater,int durable,long settleTicks) {
        Step(Spot spot,SpongeSearch.Plan drain,int removed) {
            this(spot,drain,removed,0,Set.of(),drain!=null&&(!drain.edges().isEmpty()||drain.uncertainEdges()>0),false,
                    drain==null?Set.of():drain.edges(),Set.of(),Map.of(),removed,0);
        }
        int totalDry() { return Math.max(0,durable); }
    }
    record Divider(boolean xAxis, int at, Set<BlockPos> blocks,List<Step> route) {
        Divider(boolean xAxis,int at,Set<BlockPos> blocks){this(xAxis,at,blocks,List.of());}
        boolean automatic(){return !route.isEmpty();}
    }
    record Line(boolean alongX, int across, int from, int to, double y, boolean open) {}
    record Result(WaterSurvey.MapView survey, Set<BlockPos> pocket, List<Step> steps, int unplanned,
                  Divider suggestion, Divider modeled, boolean partial, boolean open, boolean refill, int pockets, List<Line> lines,
                  List<DrainShape.Face> faces,Drainage.Summary drainage,boolean partitionRequired,Map<BlockPos,Integer> waterCodes) {
        Result(WaterSurvey.MapView survey,Set<BlockPos> pocket,List<Step> steps,int unplanned,Divider suggestion,Divider modeled,
               boolean partial,boolean open,boolean refill,int pockets,List<Line> lines,List<DrainShape.Face> faces) {
            this(survey,pocket,steps,unplanned,suggestion,modeled,partial,open,refill,pockets,lines,faces,null,false,Map.of());
        }
        Result(WaterSurvey.MapView survey,Set<BlockPos> pocket,List<Step> steps,int unplanned,Divider suggestion,Divider modeled,
               boolean partial,boolean open,boolean refill,int pockets,List<Line> lines,List<DrainShape.Face> faces,Drainage.Summary drainage) {
            this(survey,pocket,steps,unplanned,suggestion,modeled,partial,open,refill,pockets,lines,faces,drainage,false,Map.of());
        }
    }
    private record Immediate(Spot spot,SpongeSearch.Plan drain,int removed,List<BlockPos> now,int sources,double priority) {}
    record Evaluated(Step step,WaterSettlement.State state,boolean partial,double score) {}
    private record Split(Divider wall, Set<BlockPos> pocket) {}
    private record Lane(boolean xAxis, int across, double y, boolean open) {}

    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed) {
        return plan(map,placements,heights,proposed,null);
    }
    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,Drainage.Data data) {
        if(data!=null)return plan(map,placements,heights,proposed,data,map.seed()==null?Vec3.ZERO:Vec3.atCenterOf(map.seed()),true);
        return coverage(map,placements,heights,proposed,true);
    }

    // Geometry fixtures without fluid metadata.
    private static Result coverage(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,boolean walls) {
        int pockets=components(map.water());
        Split split=proposed==null||pockets!=1?null:split(map,proposed.xAxis,proposed.at);
        Set<BlockPos> pocket=split==null?map.water():split.pocket,wall=split==null?Set.of():split.wall.blocks;
        var remaining=new HashSet<>(pocket);var used=new HashSet<BlockPos>();var steps=new ArrayList<Step>();
        boolean open=!Collections.disjoint(pocket,map.open()),refill=false;
        for(int i=0;i<Math.min(MAX_STEPS,placements.size())&&!remaining.isEmpty();i++){
            Step best=null;
            var available=new ArrayList<Spot>();
            for(var spot:placements){
                interrupted();
                if(used.contains(spot.pos)||wall.contains(spot.pos)||wall.contains(spot.support))continue;
                if(pocket.contains(spot.support)&&!remaining.contains(spot.support)&&map.cell(spot.support)!=SpongeSearch.Cell.WATERLOGGED)continue;
                if(!remaining.contains(spot.pos)&&Arrays.stream(SIDES).noneMatch(d->remaining.contains(spot.pos.relative(d))))continue;
                available.add(spot);
            }
            var sample=new LinkedHashSet<Spot>();
            spread(sample,available,MAX_SPOTS);
            for(var spot:sample){
                var search=new SpongeSearch(spot.pos,p->remaining.contains(p)?map.cell(p):
                        wall.contains(p)||used.contains(p)||pocket.contains(p)?SpongeSearch.Cell.DRY:
                        map.cell(p).absorbable()?SpongeSearch.Cell.UNKNOWN:map.cell(p));
                while(search.result()==null)search.advance(128);
                var drain=search.result();int removed=drain.absorbed().size()+(remaining.contains(spot.pos)?1:0);
                if(removed==0)continue;
                var step=new Step(spot,drain,removed);
                if(best==null||better(step,best,i==0,open?-1:remaining.size()))best=step;
                else if(i>0 && !better(best,step,false,open?-1:remaining.size())){
                    var prior=steps.getLast().spot.pos;
                    if(prior.distSqr(spot.pos)<prior.distSqr(best.spot.pos))best=step;
                }
            }
            if(best==null)break;
            steps.add(best);remaining.remove(best.spot.pos);remaining.removeAll(best.drain.absorbed());used.add(best.spot.pos);
            refill|=best.refill();
        }
        boolean partial=partial(map,pocket);
        var suggestion=walls&&split==null&&pockets==1&&(open||steps.size()>1||!remaining.isEmpty())?suggest(map):null;
        return new Result(map,pocket,List.copyOf(steps),remaining.size(),suggestion,split==null?null:split.wall,
                partial,open,refill,split==null?pockets:1,outline(pocket,map.open(),heights),
                steps.isEmpty()?List.of():DrainShape.mesh(steps.getFirst().drain(),pocket,heights));
    }

    private static final int MAX_EVAL_ROUTE=3000;
    private static final long MAX_VIRTUAL_WORK=8_000_000L;

    /** Compare three-placement branches after each sponge reaches equilibrium. */
    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,Drainage.Data data,Vec3 eye,boolean walls){
        return plan(map,placements,heights,proposed,data,eye,walls,null);
    }

    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,
                       Drainage.Data data,Vec3 eye,boolean walls,Consumer<Result> preview){
        int pockets=components(map.water());
        var split=proposed==null||pockets!=1?null:split(map,proposed.xAxis,proposed.at);
        Set<BlockPos> pocket=split==null?map.water():split.pocket,wall=split==null?Set.of():split.wall.blocks;
        var state=WaterSettlement.initial(data,pocket,wall);
        boolean partial=partial(map,pocket)||state.partial(),open=!Collections.disjoint(pocket,map.open());
        boolean limited=false,refill=false,renewalRisk=false,partition=false;
        if(split!=null){
            var real=WaterSettlement.settle(state,data.renewal());state=real.state();partial|=real.partial();limited|=real.limited();
            pocket=state.pocketWater();
        }
        var initial=state;var initialWet=Set.copyOf(state.pocketWater());int initialSources=sources(state),natural=0;
        if(pockets>1 && split==null && !open && data.renewal() && initialWet.size()>160){
            var existing=DividerLayout.existing(map,placements,data,eye);
            if(existing!=null){
                var route=new Result(map,initialWet,List.of(),initialWet.size(),existing,null,partial,false,false,
                        pockets,List.of(),List.of(),null,false,dynamicCodes(initial));
                return afterConstruction(route,heights);
            }
        }
        var steps=new ArrayList<Step>();var budget=new Budget();
        var cursor=eye;
        int previewAt=3;
        while(!state.pocketWater().isEmpty()&&steps.size()<MAX_STEPS&&!limited){
            interrupted();
            int beforeSources=sources(state);var beforeSet=state.pocketWater();int beforeWet=beforeSet.size();
            if(beforeSources==0){
                var after=WaterSettlement.settle(state,data.renewal());state=after.state();
                natural+=Math.max(0,beforeWet-state.pocketWater().size());partial|=after.partial();limited|=after.limited();
                break;
            }
            var choices=frontier(state,placements,cursor,steps.isEmpty(),true);
            if(choices.isEmpty()) {
                var baseline=WaterSettlement.settle(state,data.renewal());
                natural+=Math.max(0,beforeWet-baseline.state().pocketWater().size());
                state=baseline.state();partial|=baseline.partial();limited|=baseline.limited();
                break;
            }
            // Compare geographically different starts, then expand the best few.
            int refillsBefore=budget.refills;
            var starts=new ArrayList<Evaluated>();
            for(var candidate:choices) {
                if(budget.exhausted())break;
                var e=evaluate(state,candidate,data.renewal(),budget);
                if(e!=null)starts.add(e);
                if(e!=null && e.state.pocketWater().isEmpty())break;
            }
            starts.sort(Comparator.comparingDouble((Evaluated e)->e.score).reversed());
            // Include the best dry footprint even when another option removes
            // more sources but leaves flowing water in their place.
            var driest=starts.stream().max(Comparator.comparingInt(e->e.step.durable)).orElse(null);
            if(driest!=null && starts.indexOf(driest)>=3){
                starts.remove(driest);
                starts.add(2,driest);
            }
            List<Evaluated> winning=List.of();
            double high=Double.NEGATIVE_INFINITY;
            for(var start:starts.subList(0,Math.min(beforeWet<=160?10:3,starts.size()))) {
                var path=new ArrayList<Evaluated>();
                path.add(start);
                double score=start.score-Math.min(60,cursor.distanceTo(start.step.spot.hit)*2);
                var tail=start;
                while(path.size()<3 && steps.size()+path.size()<MAX_STEPS && !budget.exhausted()
                        && !tail.state.pocketWater().isEmpty() && sources(tail.state)>0) {
                    var options=frontier(tail.state,placements,tail.step.spot.hit,false,false);
                    Evaluated next=null;
                    for(var candidate:options) {
                        var e=evaluate(tail.state,candidate,data.renewal(),budget);
                        if(e!=null){
                            double travel=Math.min(60,tail.step.spot.hit.distanceTo(e.step.spot.hit)*2);
                            if(next==null || e.score-travel>next.score)
                                next=new Evaluated(e.step,e.state,e.partial,e.score-travel);
                        }
                        if(budget.exhausted())break;
                    }
                    if(next==null)break;
                    path.add(next);score+=next.score;tail=next;
                }
                if(tail.state.pocketWater().isEmpty()){
                    double distance=cursor.distanceTo(start.step.spot.hit);
                    for(int i=1;i<path.size();i++)distance+=path.get(i-1).step.spot.hit.distanceTo(path.get(i).step.spot.hit);
                    score=1e7-path.size()*10000-distance;
                }
                if(score>high){high=score;winning=path;}
                if(tail.state.pocketWater().isEmpty() && path.size()==1)break;
            }
            if(winning.isEmpty()){
                if(budget.refills>refillsBefore){partition=true;refill=true;renewalRisk=true;}
                else limited=true;
                break;
            }
            for(var e:winning) {
                var step=e.step;
                steps.add(step);cursor=step.spot.hit;
                state=e.state;partial|=e.partial;refill|=step.refill();renewalRisk|=step.renewalRisk();
                natural+=step.settling().size();
            }
            if(preview!=null && !(walls && data.renewal() && initialWet.stream().anyMatch(p->initialWet.contains(p.above(2)))) && steps.size()>=previewAt && !state.pocketWater().isEmpty()) {
                // Published steps can be played while the rest of the route is calculated.
                var codes=dynamicCodes(initial);
                var draw=heightMap(heights,codes);
                preview.accept(new Result(map,initialWet,List.copyOf(steps),state.pocketWater().size(),null,null,
                        true,open,refill,pockets,outline(initialWet,map.open(),draw),
                        DrainShape.mesh(steps.getFirst().drain(),initialWet,draw),
                        new Drainage.Summary(initialSources,initialWet.size()-initialSources,natural,sources(state),true,renewalRisk),
                        false,codes));
                previewAt*=4;
            }
            if(budget.exhausted()){limited=true;break;}
        }
        if(!state.pocketWater().isEmpty()&&(steps.size()>=MAX_STEPS||budget.exhausted())){limited=true;partition|=data.renewal()&&refill;}
        Divider suggestion=null;
        if(walls && pockets==1 && split==null && initialSources>1 && !open && data.renewal()
                && (!state.pocketWater().isEmpty() || steps.size()>initialWet.size()/24)
                && initialWet.stream().anyMatch(p->initialWet.contains(p.above(2)))){
            var layout=DividerLayout.find(map,placements,data,eye);
            if(layout!=null && (!state.pocketWater().isEmpty() || layout.route.size()*2<steps.size())){
                suggestion=layout;
                steps.clear();
                state=initial;
                natural=0;
                partition=true;
            }
        }
        if(suggestion==null && walls && split==null && pockets==1 && initialSources>1 && !state.pocketWater().isEmpty())
            suggestion=suggest(map,placements,data,eye);
        var codes=dynamicCodes(initial);var drawHeights=heightMap(heights,codes);
        var summary=new Drainage.Summary(initialSources,initialWet.size()-initialSources,natural,sources(state),partial||limited,renewalRisk);
        return new Result(map,initialWet,List.copyOf(steps),state.pocketWater().size(),suggestion,split==null?null:split.wall,
                partial||limited,open,refill,components(initialWet),outline(initialWet,map.open(),drawHeights),
                steps.isEmpty()?List.of():DrainShape.mesh(steps.getFirst().drain(),initialWet,drawHeights),summary,partition,codes);
    }
    static Result afterConstruction(Result old,Map<BlockPos,Float> heights){
        var wall=old.suggestion();
        var remaining=new HashSet<>(old.pocket());
        remaining.removeAll(wall.blocks);
        var codes=new HashMap<>(old.waterCodes());
        codes.keySet().retainAll(remaining);
        var wet=Set.copyOf(remaining);
        var steps=wall.route;
        int sources=(int)codes.values().stream().filter(c->c==8).count();
        var summary=new Drainage.Summary(sources,wet.size()-sources,0,0,old.partial,false);
        return new Result(old.survey,wet,steps,0,null,null,old.partial,old.open,
                steps.stream().anyMatch(Step::refill),components(wet),outline(wet,old.survey.open(),heights),
                DrainShape.mesh(steps.getFirst().drain,wet,heights),summary,false,Map.copyOf(codes));
    }

    private static boolean partial(WaterSurvey.MapView map,Set<BlockPos> pocket){
        return map.seed()==null||!Collections.disjoint(pocket,map.blind())||!map.unseenHistory().isEmpty()
                ||!Collections.disjoint(map.bridges(),map.blind())||pocket.isEmpty()&&!map.blind().isEmpty();
    }
    private static boolean touchesWet(Set<BlockPos> water,BlockPos p){
        for(var d:SIDES)if(water.contains(p.relative(d)))return true;return false;
    }
    private static int sources(WaterSettlement.State state){
        int n=0;for(var p:state.pocketWater())if(state.code(p)==8)n++;return n;
    }
    private static Map<BlockPos,Integer> dynamicCodes(WaterSettlement.State state){
        var result=new HashMap<BlockPos,Integer>();for(var p:state.pocketWater())result.put(p,state.code(p));return Map.copyOf(result);
    }
    private static Map<BlockPos,Float> heightMap(Map<BlockPos,Float> known,Map<BlockPos,Integer> codes){
        var h=new HashMap<>(known);codes.forEach((p,c)->h.put(p,Math.min(8,c)/9f));return h;
    }
    static final class Budget {
        int evals,refills;
        long work;
        void charge(WaterSettlement.Result r){evals++;work+=Math.max(1,r.work());}
        boolean exhausted(){return evals>=MAX_EVAL_ROUTE || work>=MAX_VIRTUAL_WORK;}
    }

    static Evaluated simulate(WaterSettlement.State state,Spot spot,boolean renewal,Budget budget){
        var p=spot.pos;
        if(!state.pocketWater().contains(p) || !spot.midair() && !state.supportExists(spot.support))return null;
        var search=new SpongeSearch(p,q->state.fixedExternal().contains(q)?SpongeSearch.Cell.UNKNOWN:state.cell(q));
        while(search.result()==null)search.advance(128);
        var drain=search.result();
        var now=new ArrayList<>(drain.absorbed());now.add(p);
        return evaluate(state,new Immediate(spot,drain,now.size(),now,0,0),renewal,budget);
    }

    private static Evaluated evaluate(WaterSettlement.State state,Immediate c,boolean renewal,Budget budget) {
        interrupted();
        var r=WaterSettlement.afterSponge(state,c.spot.pos,c.drain.absorbed(),renewal);
        budget.charge(r);
        if(r.limited())return null;
        var next=r.state();
        int removedSources=sources(state)-sources(next);
        int durable=state.pocketWater().size()-next.pocketWater().size();
        // Replacing water with a sponge is displacement, not lasting drainage.
        int displaced=state.pocketWater().contains(c.spot.pos)?1:0;
        int displacedSource=state.code(c.spot.pos)==8?1:0;
        if(!next.pocketWater().isEmpty() && durable<=displaced && removedSources<=displacedSource){
            budget.refills++;
            return null;
        }
        var back=new HashSet<BlockPos>();var renewed=new HashSet<BlockPos>();
        var settles=new HashSet<BlockPos>();var expected=new HashMap<BlockPos,Integer>();
        var touched=new HashSet<>(r.touched());touched.addAll(c.now);touched.add(c.spot.pos);
        for(var p:touched){
            int code=next.code(p);expected.put(p,code);
            boolean absorbed=c.now.contains(p);
            if(absorbed&&code>0)back.add(p);
            if(code==8&&(state.code(p)!=8||absorbed))renewed.add(p);
            if(code==0&&state.code(p)>0&&!absorbed)settles.add(p);
        }
        var actual=new SpongeSearch.Plan(c.spot.pos,c.drain.absorbed(),Set.copyOf(back),c.drain.uncertainEdges(),c.drain.partial()||r.partial());
        var step=new Step(c.spot,actual,c.removed,removedSources,Set.copyOf(settles),!back.isEmpty(),
                !renewed.isEmpty(),Set.copyOf(back),Set.copyOf(renewed),Map.copyOf(expected),durable,r.ticks());
        double score=removedSources*3+durable-back.size()*.05-1;
        if(next.pocketWater().isEmpty())score+=500;
        return new Evaluated(step,next,r.partial(),score);
    }

    private record Ranked(Spot spot,double rank) {}
    private static List<Immediate> frontier(WaterSettlement.State state,List<Spot> spots,Vec3 cursor,boolean first,boolean broad) {
        var water=state.pocketWater();
        var ranked=new ArrayList<Ranked>();
        var regions=new LinkedHashMap<Long,Ranked>();
        for(var s:spots) {
            var p=s.pos;
            if(state.blocked().contains(p) || state.blocked().contains(s.support)
                    || (s.midair()?!water.contains(p):!state.supportExists(s.support)))continue;
            if(!water.contains(p)&&!touchesWet(water,p))continue;
            double distance=Math.sqrt(s.hit.distanceToSqr(cursor));
            int sides=0;
            for(var d:Direction.Plane.HORIZONTAL)if(!water.contains(p.relative(d)))sides++;
            // Stagger the sample grid across layers.
            int y=Math.floorDiv(p.getY(),4);
            int x=Math.floorDiv(p.getX()+2*(y&1),5);
            int z=Math.floorDiv(p.getZ()+2*((x+y)&1),5);
            double rank=(state.code(p)==8?12:0)+(water.contains(p.above())?0:8)
                    +sides*3+(first&&s.inReach?10:0)-Math.min(24,distance*.85);
            var r=new Ranked(s,rank);ranked.add(r);
            regions.merge(BlockPos.asLong(x,y,z),r,(a,b)->a.rank>=b.rank?a:b);
        }
        var candidates=new LinkedHashSet<Ranked>();
        int cap=water.size()<=160?Math.max(MAX_SPOTS,ranked.size()):broad?MAX_SPOTS:48;
        ranked.stream().sorted(Comparator.comparingDouble(Ranked::rank).reversed()).limit(cap/3).forEach(candidates::add);
        spread(candidates,new ArrayList<>(regions.values()),cap/3);
        spread(candidates,ranked,cap-candidates.size());
        // Preserve scarce source sites even when the spatial sample is full.
        if(broad && sources(state)<=24) {
            ranked.stream().filter(r->state.code(r.spot.pos)==8).forEach(candidates::add);
        }
        var choices=new ArrayList<Immediate>();
        for(var r:candidates){
            interrupted();
            var p=r.spot.pos;
            var search=new SpongeSearch(p,q->state.fixedExternal().contains(q)?SpongeSearch.Cell.UNKNOWN:state.cell(q));
            while(search.result()==null)search.advance(128);
            var drain=search.result();
            var now=new ArrayList<>(drain.absorbed());
            if(water.contains(p))now.add(p);
            int count=0;for(var q:now)if(state.code(q)==8)count++;
            if(count==0)continue;
            choices.add(new Immediate(r.spot,drain,now.size(),List.copyOf(now),count,
                    count*3+drain.sheltered()*.55+r.rank));
        }
        choices.sort(Comparator.comparingDouble(Immediate::priority).reversed());
        var diverse=new LinkedHashSet<Immediate>();
        int limit=water.size()<=160?(broad?32:6):broad?10:2;
        if(water.size()<=160){
            // A finishing placement can be several blocks from the previous sponge.
            choices.stream().filter(c->c.removed==water.size()).findFirst().ifPresent(diverse::add);
            if(broad)choices.stream().sorted(Comparator.comparingInt(Immediate::sources).reversed())
                    .limit(10).forEach(diverse::add);
        }
        // Deep interior sites win on immediate volume. Include exposed
        // shoreline alternatives in the fluid simulation as well.
        if(broad && water.size()>64){
            choices.stream().filter(c->!water.contains(c.spot.pos.above()))
                    .sorted(Comparator.comparingLong(c->java.util.stream.Stream.of(Direction.NORTH,Direction.SOUTH,
                            Direction.WEST,Direction.EAST).filter(d->water.contains(c.spot.pos.relative(d))).count()))
                    .limit(3).forEach(diverse::add);
        }
        for(var c:choices) {
            if(diverse.stream().noneMatch(d->d.spot.pos.distManhattan(c.spot.pos)<4))diverse.add(c);
            if(diverse.size()>=limit-1)break;
        }
        if(!choices.isEmpty())diverse.add(choices.stream().max(Comparator.comparingInt(Immediate::sources)).orElseThrow());
        for(var c:choices){if(diverse.size()>=limit)break;diverse.add(c);}
        return List.copyOf(diverse);
    }

    private static <T> void spread(Set<T> out,List<T> items,int slots) {
        if(slots<=0)return;
        if(items.size()<=slots){out.addAll(items);return;}
        for(int i=0;i<slots;i++)out.add(items.get((int)((long)i*(items.size()-1)/Math.max(1,slots-1))));
    }

    /** A confirmed placement consumes its exact predicted post-settle state. */
    static Result advance(Result old,Map<BlockPos,Float> heights) {
        if(old.steps().isEmpty())return old;
        var step=old.steps().getFirst();var remaining=new HashSet<>(old.pocket());
        var codes=new HashMap<>(old.waterCodes());
        if(step.expectedWater().isEmpty()){
            remaining.remove(step.spot().pos());remaining.removeAll(step.drain().absorbed());remaining.removeAll(step.settling());
            codes.keySet().retainAll(remaining);
        } else for(var e:step.expectedWater().entrySet()){
            if(e.getValue()==0){remaining.remove(e.getKey());codes.remove(e.getKey());}
            else{remaining.add(e.getKey());codes.put(e.getKey(),e.getValue());}
        }
        var steps=List.copyOf(old.steps().subList(1,old.steps().size()));var d=old.drainage();
        if(d!=null) {
            int src=0;for(int code:codes.values())if(code==8)src++;
            d=new Drainage.Summary(src,Math.max(0,remaining.size()-src),Math.max(0,d.natural()-step.settling().size()),
                    d.unplannedSources(),d.unknownFeed(),d.renewalRisk());
        }
        var drawHeights=heightMap(heights,codes);
        return new Result(old.survey(),Set.copyOf(remaining),steps,old.unplanned(),old.suggestion(),old.modeled(),
                old.partial(),old.open(),old.refill(),components(remaining),outline(remaining,old.survey().open(),drawHeights),
                steps.isEmpty()?List.of():DrainShape.mesh(steps.getFirst().drain(),remaining,drawHeights),d,old.partitionRequired(),Map.copyOf(codes));
    }

    private static int components(Set<BlockPos> water) {
        var todo=new HashSet<>(water); var queue=new ArrayDeque<BlockPos>(); int count=0;
        while(!todo.isEmpty()) {
            var start=todo.iterator().next(); todo.remove(start); queue.add(start); count++;
            while(!queue.isEmpty()) {
                var p=queue.removeFirst();
                for(var side:SIDES) {
                    var n=p.relative(side); if(todo.remove(n)) queue.addLast(n);
                }
            }
        }
        return count;
    }

    private static boolean better(Step a, Step b, boolean first, int complete) {
        // A single remaining source can refill a room.
        if ((a.removed==complete)!=(b.removed==complete)) return a.removed==complete;
        // Prefer a spot within use range when it saves about as much water.
        int aScore = a.drain.sheltered() + (a.removed - a.drain.absorbed().size());
        int bScore = b.drain.sheltered() + (b.removed - b.drain.absorbed().size());
        if (first) { aScore += a.spot.inReach ? 3 : 0; bScore += b.spot.inReach ? 3 : 0; }
        if (aScore != bScore) return aScore > bScore;
        if (a.removed != b.removed) return a.removed > b.removed;
        if (a.drain.partial() != b.drain.partial()) return !a.drain.partial();
        return a.spot.inReach && !b.spot.inReach;
    }

    static List<Spot> sample(List<Spot> valid,Vec3 eye,BlockPos seed,Set<BlockPos> water) {
        return sample(valid,eye,seed,water,Set.of());
    }
    static List<Spot> sample(List<Spot> valid,Vec3 eye,BlockPos seed,Set<BlockPos> water,Set<BlockPos> sources) {
        if (valid.size()<=MAX_SPOTS) return List.copyOf(valid);
        Comparator<Spot> order=Comparator.comparingInt((Spot s)->s.pos.getX())
                .thenComparingInt(s->s.pos.getZ()).thenComparingInt(s->s.pos.getY());
        var sorted=valid.stream().sorted(order).toList();
        var sample=new LinkedHashSet<Spot>();
        // Reserve sample slots near isolated sources.
        var feed=sources.stream().filter(water::contains).sorted(Comparator.comparingInt((BlockPos p)->p.getX())
                .thenComparingInt(p->p.getZ()).thenComparingInt(p->p.getY())).toList();
        int focuses=Math.min(64,feed.size()), per=focuses==0?0:Math.min(8,64/focuses);
        for(int i=0;i<focuses;i++) {
            var p=feed.get(focuses==1?0:(int)((long)i*(feed.size()-1)/(focuses-1)));
            sorted.stream().filter(s->s.pos().distManhattan(p)<=SpongeSearch.RANGE)
                    .sorted(Comparator.comparingInt(s->s.pos().distManhattan(p))).limit(per).forEach(sample::add);
        }
        // Packed positions wrap at Z zero, so sort by signed coordinates.
        long x=0,y=0,z=0;
        for(var p:water) { x+=p.getX(); y+=p.getY(); z+=p.getZ(); }
        double n=Math.max(1,water.size());
        var center=new Vec3(x/n+.5,y/n+.5,z/n+.5);
        for (var focus:List.of(Vec3.atCenterOf(seed),center)) {
            sorted.stream().sorted(Comparator.comparingDouble(s->Vec3.atCenterOf(s.pos).distanceToSqr(focus)))
                    .limit(6).forEach(sample::add);
        }
        sorted.stream().filter(Spot::inReach)
                .sorted(Comparator.comparingDouble(s->Vec3.atCenterOf(s.pos).distanceToSqr(eye)))
                .limit(12).forEach(sample::add);
        int slots=MAX_SPOTS-sample.size();
        for(int i=0;i<slots;i++) sample.add(sorted.get(slots==1?sorted.size()/2:(int)((long)i*(sorted.size()-1)/(slots-1))));
        for(var spot:sorted) { if(sample.size()>=MAX_SPOTS)break; sample.add(spot); }
        return List.copyOf(sample);
    }

    private static void interrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static Divider suggest(WaterSurvey.MapView map) {
        return suggest(map,List.of(),null,Vec3.ZERO);
    }

    private record WallOption(Split split,double cost) {}
    private static Divider suggest(WaterSurvey.MapView map,List<Spot> placements,Drainage.Data data,Vec3 eye) {
        var shortlist=new ArrayList<WallOption>();
        for (boolean xAxis : new boolean[]{true, false}) {
            var planes=new TreeMap<Integer,Integer>();
            for(var p:map.water())planes.merge(coordinate(p,xAxis),1,Integer::sum);
            if(planes.size()<3)continue;
            int min=planes.firstKey(),max=planes.lastKey();
            // Compare a bounded spread of actual water cross-sections, preferring
            // narrow throats without scanning coordinate gaps in long bodies.
            var eligible=planes.entrySet().stream().filter(e->e.getKey()>min&&e.getKey()<max)
                    .sorted(Comparator.<Map.Entry<Integer,Integer>>comparingInt(Map.Entry::getValue).thenComparingInt(Map.Entry::getKey)).toList();
            var candidates=new LinkedHashSet<Integer>();
            if(eligible.size()<=128)eligible.forEach(e->candidates.add(e.getKey()));
            else {
                for(int i=0;i<64;i++)candidates.add(eligible.get(i).getKey());
                var spatial=eligible.stream().map(Map.Entry::getKey).sorted().toList();
                for(int i=0;i<64;i++)candidates.add(spatial.get((int)((long)i*(spatial.size()-1)/63)));
            }
            for(int k:candidates) {
                interrupted();
                Split s = split(map, xAxis, k);
                if (s == null || !Collections.disjoint(s.pocket, map.open())) continue;
                int a = s.pocket.size(), b = map.water().size() - a - s.wall.blocks.size();
                if (Math.min(a,b) < Math.max(4,s.wall.blocks.size()*4)) continue;
                // Prefer a short cross-section that separates two useful amounts of water.
                int exposed = 0;
                for (BlockPos w : s.wall.blocks) for (Direction side : SIDES) {
                    var n = w.relative(side);
                    if (coordinate(n,xAxis) == k && map.water().contains(n) && !s.wall.blocks.contains(n)) exposed++;
                }
                double cost = (s.wall.blocks.size() + .5 * exposed) / Math.sqrt(Math.min(a,b));
                shortlist.add(new WallOption(s,cost));
                shortlist.sort(Comparator.comparingDouble(WallOption::cost));
                if(shortlist.size()>5)shortlist.removeLast();
            }
        }
        if(shortlist.isEmpty())return null;
        if(data==null)return shortlist.getFirst().split.wall;
        // Estimate how many sources each sponge clears on both sides.
        double bestCost=Double.POSITIVE_INFINITY;
        Divider best=null;
        for(var option:shortlist){
            var s=option.split;
            var other=new HashSet<>(map.water());
            other.removeAll(s.pocket);other.removeAll(s.wall.blocks);
            double cost=option.cost;
            for(var side:List.of(s.pocket,other)){
                var initial=WaterSettlement.initial(data,side,s.wall.blocks);
                var state=WaterSettlement.settle(initial,data.renewal()).state();
                int count=sources(state),gain=0;
                for(var c:frontier(state,placements,eye,false,false)){
                    var result=WaterSettlement.afterSponge(state,c.spot.pos,c.drain.absorbed(),data.renewal());
                    if(!result.limited())gain=Math.max(gain,count-sources(result.state()));
                }
                cost+=count/(double)Math.max(1,gain)/Math.sqrt(map.water().size());
            }
            if(cost<bestCost){bestCost=cost;best=s.wall;}
        }
        return best;
    }

    private static int coordinate(BlockPos p, boolean xAxis) { return xAxis ? p.getX() : p.getZ(); }

    private static Split split(WaterSurvey.MapView map, boolean axis, int k) {
        if (!map.water().contains(map.seed()) || coordinate(map.seed(),axis) == k) return null;
        var pocket = new HashSet<BlockPos>();
        var wall = new LinkedHashSet<BlockPos>();
        var q = new ArrayDeque<BlockPos>(); q.add(map.seed()); pocket.add(map.seed());
        while (!q.isEmpty()) {
            var p = q.removeFirst();
            for (Direction side : SIDES) {
                var n = p.relative(side);
                if (!map.water().contains(n) || pocket.contains(n)) continue;
                if (coordinate(n,axis) == k) {
                    if (map.cell(n) == SpongeSearch.Cell.WATERLOGGED || wall.size() >= 256 && !wall.contains(n)) return null;
                    wall.add(n);
                } else if (pocket.add(n)) q.add(n);
            }
        }
        if (wall.isEmpty() || pocket.size() + wall.size() >= map.water().size()) return null;
        return new Split(new Divider(axis,k,Set.copyOf(wall)), Set.copyOf(pocket));
    }

    private static List<Line> outline(Set<BlockPos> water, Set<BlockPos> open, Map<BlockPos,Float> heights) {
        Map<Lane,TreeSet<Integer>> runs = new HashMap<>();
        for (BlockPos p : water) {
            if (water.contains(p.above())) continue;
            double y = p.getY() + heights.getOrDefault(p,8f/9) + .015;
            for (Direction s : Direction.Plane.HORIZONTAL) {
                if (water.contains(p.relative(s))) continue;
                boolean xAxis = s.getAxis() == Direction.Axis.Z;
                int start = xAxis ? p.getX() : p.getZ(), across = xAxis ? p.getZ() : p.getX();
                if (s == Direction.SOUTH || s == Direction.EAST) across++;
                runs.computeIfAbsent(new Lane(xAxis,across,y,open.contains(p)), key -> new TreeSet<>()).add(start);
            }
        }
        var result = new ArrayList<Line>();
        for (var e : runs.entrySet()) {
            var lane = e.getKey(); int from = 0, last = Integer.MIN_VALUE;
            for (int i : e.getValue()) {
                if (last == Integer.MIN_VALUE) from = i;
                else if (i != last+1) {
                    result.add(new Line(lane.xAxis,lane.across,from,last+1,lane.y,lane.open));
                    from = i;
                }
                last = i;
            }
            result.add(new Line(lane.xAxis,lane.across,from,last+1,lane.y,lane.open));
        }
        return List.copyOf(result);
    }
}
