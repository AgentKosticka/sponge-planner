package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.concurrent.CancellationException;

/** Works on an immutable survey. This class never calls into a level. */
final class DrainRoute {
    static final int MAX_SPOTS = 192, MAX_STEPS = 96;
    static final Direction[] SIDES = Direction.values();

    record Spot(BlockPos pos, BlockPos support, Vec3 hit, boolean inReach) {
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
    record Divider(boolean xAxis, int at, Set<BlockPos> blocks) {}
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
    private record Immediate(Spot spot,SpongeSearch.Plan drain,int removed,List<BlockPos> now,int sources) {}
    private record Evaluated(Step step,WaterSettlement.State state,boolean partial,long work) {}
    private record Split(Divider wall, Set<BlockPos> pocket) {}
    private record Lane(boolean xAxis, int across, double y, boolean open) {}

    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed) {
        return plan(map,placements,heights,proposed,null);
    }
    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,Drainage.Data data) {
        if(data!=null)return planSettled(map,placements,heights,proposed,data);
        // Immediate absorption fixtures also exercise the geometry planner without
        // fluid metadata. The live client always uses the settled-water path.
        int pockets=components(map.water());
        Split split=proposed==null||pockets!=1?null:split(map,proposed.xAxis,proposed.at);
        Set<BlockPos> pocket=split==null?map.water():split.pocket,wall=split==null?Set.of():split.wall.blocks;
        var remaining=new HashSet<>(pocket);var used=new HashSet<BlockPos>();var steps=new ArrayList<Step>();
        boolean open=!Collections.disjoint(pocket,map.open()),refill=false;
        for(int i=0;i<Math.min(MAX_STEPS,placements.size())&&!remaining.isEmpty();i++){
            Step best=null;
            for(var spot:placements){
                interrupted();
                if(used.contains(spot.pos)||wall.contains(spot.pos)||wall.contains(spot.support))continue;
                if(pocket.contains(spot.support)&&!remaining.contains(spot.support)&&map.cell(spot.support)!=SpongeSearch.Cell.WATERLOGGED)continue;
                if(!remaining.contains(spot.pos)&&Arrays.stream(SIDES).noneMatch(d->remaining.contains(spot.pos.relative(d))))continue;
                var search=new SpongeSearch(spot.pos,p->remaining.contains(p)?map.cell(p):
                        wall.contains(p)||used.contains(p)||pocket.contains(p)?SpongeSearch.Cell.DRY:
                        map.cell(p).absorbable()?SpongeSearch.Cell.UNKNOWN:map.cell(p));
                while(search.result()==null)search.advance(128);
                var drain=search.result();int removed=drain.absorbed().size()+(remaining.contains(spot.pos)?1:0);
                if(removed==0)continue;
                var step=new Step(spot,drain,removed);
                if(best==null||better(step,best,i==0,open?-1:remaining.size()))best=step;
            }
            if(best==null)break;
            steps.add(best);remaining.remove(best.spot.pos);remaining.removeAll(best.drain.absorbed());used.add(best.spot.pos);
            refill|=best.refill();
        }
        boolean partial=partial(map,pocket);
        var suggestion=split==null&&pockets==1&&(open||steps.size()>1||!remaining.isEmpty())?suggest(map):null;
        return new Result(map,pocket,List.copyOf(steps),remaining.size(),suggestion,split==null?null:split.wall,
                partial,open,refill,split==null?pockets:1,outline(pocket,map.open(),heights),
                steps.isEmpty()?List.of():DrainShape.mesh(steps.getFirst().drain(),pocket,heights));
    }

    private static final int MAX_EVAL_PER_STEP=128, MAX_EVAL_ROUTE=2304;
    private static final long MAX_VIRTUAL_WORK=8_000_000L;

    /** Every accepted sponge is evaluated on the preceding settled equilibrium,
     * not the set of blocks that vanished during its immediate absorption. */
    private static Result planSettled(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,Drainage.Data data){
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
        var steps=new ArrayList<Step>();var used=new HashSet<BlockPos>();int evals=0;long work=0;
        while(!state.pocketWater().isEmpty()&&steps.size()<MAX_STEPS&&!limited){
            interrupted();
            int beforeSources=sources(state);var beforeSet=state.pocketWater();int beforeWet=beforeSet.size();
            if(beforeSources==0){
                var after=WaterSettlement.settle(state,data.renewal());state=after.state();
                natural+=Math.max(0,beforeWet-state.pocketWater().size());partial|=after.partial();limited|=after.limited();
                break;
            }
            Evaluated best=null;boolean testedRefill=false,testedRenewal=false,someSourceReach=false;
            int local=0;int localLimit=data.renewal()&&beforeWet>256?48:MAX_EVAL_PER_STEP;
            for(int start=0; start<placements.size() && best==null && local<localLimit && evals<MAX_EVAL_ROUTE && work<MAX_VIRTUAL_WORK; start+=MAX_SPOTS){
                var immediate=new ArrayList<Immediate>();
                for(var spot:placements.subList(start,Math.min(start+MAX_SPOTS,placements.size()))){
                    interrupted();
                    if(used.contains(spot.pos)||wall.contains(spot.pos)||wall.contains(spot.support)||!state.supportExists(spot.support))continue;
                    if(!beforeSet.contains(spot.pos)&&!touchesWet(beforeSet,spot.pos))continue;
                    var current=state;var search=new SpongeSearch(spot.pos,p->current.fixedExternal().contains(p)?SpongeSearch.Cell.UNKNOWN:current.cell(p));
                    while(search.result()==null)search.advance(128);
                    var drain=search.result();var now=new ArrayList<BlockPos>(drain.absorbed().size()+1);
                    if(beforeSet.contains(spot.pos))now.add(spot.pos);
                    now.addAll(drain.absorbed());
                    int count=0;for(var p:now)if(state.code(p)==8)count++;
                    if(count==0)continue;
                    someSourceReach=true;immediate.add(new Immediate(spot,drain,now.size(),List.copyOf(now),count));
                }
                immediate.sort(Comparator.comparingInt(Immediate::sources).reversed()
                        .thenComparing(Comparator.comparingInt((Immediate v)->v.drain().sheltered()).reversed())
                        .thenComparing(Comparator.comparingInt(Immediate::removed).reversed())
                        .thenComparing(v->!v.spot().inReach()));
                // Evaluate strong immediate candidates and a spread of different
                // sites; a smaller edge drain may prevent much more refilling.
                var ordered=new LinkedHashSet<Immediate>();
                for(int i=0;i<Math.min(beforeWet>512?4:8,immediate.size());i++)ordered.add(immediate.get(i));
                var spatial=immediate.stream().sorted(Comparator.comparingInt((Immediate v)->v.spot().pos().getX())
                        .thenComparingInt(v->v.spot().pos().getZ()).thenComparingInt(v->v.spot().pos().getY())).toList();
                for(int i=0;i<Math.min(8,spatial.size());i++)ordered.add(spatial.get(spatial.size()==1?0:(int)((long)i*(spatial.size()-1)/Math.max(1,Math.min(8,spatial.size())-1))));
                ordered.addAll(immediate);
                int batch=0;
                for(var candidate:ordered){
                    interrupted();
                    if(local>=localLimit||evals>=MAX_EVAL_ROUTE||work>=MAX_VIRTUAL_WORK)break;
                    if(best!=null&&batch>=(beforeWet>512?8:beforeWet>192?12:24))break;
                    var result=WaterSettlement.afterSponge(state,candidate.spot().pos(),candidate.drain().absorbed(),data.renewal());
                    local++;evals++;batch++;work+=Math.max(1,result.work());
                    if(result.limited()){partial=true;continue;}
                    var next=result.state();int netSource=beforeSources-sources(next),netWet=beforeWet-next.pocketWater().size();
                    var absorbed=new HashSet<>(candidate.now());var back=new HashSet<BlockPos>();var renewed=new HashSet<BlockPos>();
                    var settles=new HashSet<BlockPos>();var expected=new LinkedHashMap<BlockPos,Integer>();
                    var touched=new HashSet<>(result.touched());touched.addAll(absorbed);touched.add(candidate.spot().pos());
                    for(var pos:touched){
                        int now=next.code(pos);expected.put(pos,now);
                        if(absorbed.contains(pos)&&now>0)back.add(pos);
                        if(now==8&&(state.code(pos)!=8||absorbed.contains(pos)))renewed.add(pos);
                        if(state.code(pos)>0&&now==0&&!absorbed.contains(pos))settles.add(pos);
                    }
                    testedRefill|=!back.isEmpty();testedRenewal|=!renewed.isEmpty();
                    int originSource=state.code(candidate.spot().pos())==8?1:0;
                    int originWater=beforeSet.contains(candidate.spot().pos())?1:0;
                    // Merely changing one water cell into a sponge while the
                    // rest regenerates isn't a drainage route. Stop and divide.
                    if(!next.pocketWater().isEmpty()&&netSource<=originSource&&(netSource<0||netWet<=originWater))continue;
                    // In a renewing reservoir, don't prescribe dozens of sponges
                    // that remove only a few sources while most of their footprint
                    // immediately reappears. A partition is the useful next action.
                    if(data.renewal()&&beforeWet>64&&!next.pocketWater().isEmpty()
                            && back.size()>=Math.max(8,candidate.removed()/2)
                            && netSource<Math.max(2,candidate.sources()/4)
                            && netWet<Math.max(2,candidate.removed()/4))continue;
                    var drain=candidate.drain();
                    var actual=new SpongeSearch.Plan(drain.placement(),drain.absorbed(),Set.copyOf(back),drain.uncertainEdges(),drain.partial()||result.partial());
                    var option=new Step(candidate.spot(),actual,candidate.removed(),netSource,Set.copyOf(settles),!back.isEmpty(),
                            !renewed.isEmpty(),Set.copyOf(back),Set.copyOf(renewed),Map.copyOf(expected),netWet,result.ticks());
                    var evaluated=new Evaluated(option,next,result.partial(),result.ticks());
                    if(best==null||betterSettled(option,best.step(),steps.isEmpty()))best=evaluated;
                }
            }
            if(best==null){
                if(!someSourceReach) {
                    var baseline=WaterSettlement.settle(state,data.renewal());
                    natural+=Math.max(0,beforeWet-baseline.state().pocketWater().size());
                    state=baseline.state();partial|=baseline.partial();limited|=baseline.limited();
                }
                partition=someSourceReach&&(testedRefill||testedRenewal);
                refill|=testedRefill;renewalRisk|=testedRenewal;
                limited|=local>=localLimit||evals>=MAX_EVAL_ROUTE||work>=MAX_VIRTUAL_WORK;
                break;
            }
            var step=best.step();steps.add(step);used.add(step.spot().pos());
            state=best.state();partial|=best.partial();refill|=step.refill();renewalRisk|=step.renewalRisk();natural+=step.settling().size();
            // The accepted sequence remains exact, but a large renewing pool
            // that loses sources slowly is better divided before spending a
            // long route of sponges. This is a recommendation, not impossibility.
            if(data.renewal()&&initialSources>=256&&refill&&steps.size()>=6
                    &&sources(state)>initialSources*.65
                    &&initialSources-sources(state)<steps.size()*28) {
                partition=true;break;
            }
        }
        if(!state.pocketWater().isEmpty()&&(steps.size()>=MAX_STEPS||evals>=MAX_EVAL_ROUTE||work>=MAX_VIRTUAL_WORK)){limited=true;partition|=data.renewal()&&refill;}
        var suggestion=split==null&&pockets==1&&initialSources>1&&(partition||open||steps.size()>1||!state.pocketWater().isEmpty())?suggest(map):null;
        var codes=dynamicCodes(initial);var drawHeights=heightMap(heights,codes);
        var summary=new Drainage.Summary(initialSources,initialWet.size()-initialSources,natural,sources(state),partial||limited,renewalRisk);
        return new Result(map,initialWet,List.copyOf(steps),state.pocketWater().size(),suggestion,split==null?null:split.wall,
                partial||limited,open,refill,components(initialWet),outline(initialWet,map.open(),drawHeights),
                steps.isEmpty()?List.of():DrainShape.mesh(steps.getFirst().drain(),initialWet,drawHeights),summary,partition,codes);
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
    private static boolean betterSettled(Step a,Step b,boolean first){
        if(a.sources()!=b.sources())return a.sources()>b.sources();
        if(a.durable()!=b.durable())return a.durable()>b.durable();
        if(a.refillCells().size()!=b.refillCells().size())return a.refillCells().size()<b.refillCells().size();
        if(a.drain().absorbed().isEmpty()!=b.drain().absorbed().isEmpty())return !a.drain().absorbed().isEmpty();
        return first&&a.spot().inReach()&&!b.spot().inReach();
    }

    /** A confirmed placement consumes its exact predicted post-settle state. */
    static Result advance(Result old,Map<BlockPos,Float> heights) {
        if(old.steps().isEmpty())return old;
        var step=old.steps().getFirst();var remaining=new HashSet<>(old.pocket());
        var codes=new HashMap<>(old.waterCodes());
        if(step.expectedWater().isEmpty()){
            remaining.remove(step.spot().pos());remaining.removeAll(step.drain().absorbed());remaining.removeAll(step.settling());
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
        // Leaving even one source can refill a room. Finishing the visible closed pocket
        // in one go is worth moving a few blocks to reach the right spot.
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
        // Reserve candidates around actual sources (particularly the lone elevated source
        // of a much larger puddle). The rest of the sample still spans the whole basin.
        var feed=sources.stream().filter(water::contains).sorted(Comparator.comparingInt((BlockPos p)->p.getX())
                .thenComparingInt(p->p.getZ()).thenComparingInt(p->p.getY())).toList();
        int focuses=Math.min(64,feed.size()), per=focuses==0?0:Math.min(8,64/focuses);
        for(int i=0;i<focuses;i++) {
            var p=feed.get(focuses==1?0:(int)((long)i*(feed.size()-1)/(focuses-1)));
            sorted.stream().filter(s->s.pos().distManhattan(p)<=SpongeSearch.RANGE)
                    .sorted(Comparator.comparingInt(s->s.pos().distManhattan(p))).limit(per).forEach(sample::add);
        }
        // Reserve central placements: a one-cell offset can turn a dry room into a refill.
        // Sort signed coordinates directly; packed positions wrap when Z crosses zero.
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
        Divider best = null; double bestCost = Double.POSITIVE_INFINITY;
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
                // Put the wall in the throat, not one block out in the wider room.
                double cost = (s.wall.blocks.size() + .5 * exposed) / Math.sqrt(Math.min(a,b));
                if (cost < bestCost) { best = s.wall; bestCost = cost; }
            }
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
                    if (map.cell(n) == SpongeSearch.Cell.WATERLOGGED || wall.size() >= 128 && !wall.contains(n)) return null;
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
