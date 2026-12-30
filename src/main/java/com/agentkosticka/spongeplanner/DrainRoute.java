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
    record Step(Spot spot,SpongeSearch.Plan drain,int removed,int sources,Set<BlockPos> settling,boolean refill,boolean renewalRisk,Set<BlockPos> refillCells,Set<BlockPos> renewedCells) {
        Step(Spot spot,SpongeSearch.Plan drain,int removed) { this(spot,drain,removed,0,Set.of(),drain!=null&&(!drain.edges().isEmpty()||drain.uncertainEdges()>0),false,drain==null?Set.of():drain.edges(),Set.of()); }
        int totalDry() { return removed+settling.size(); }
    }
    record Divider(boolean xAxis, int at, Set<BlockPos> blocks) {}
    record Line(boolean alongX, int across, int from, int to, double y, boolean open) {}
    record Result(WaterSurvey.MapView survey, Set<BlockPos> pocket, List<Step> steps, int unplanned,
                  Divider suggestion, Divider modeled, boolean partial, boolean open, boolean refill, int pockets, List<Line> lines, List<DrainShape.Face> faces,Drainage.Summary drainage) {
        Result(WaterSurvey.MapView survey,Set<BlockPos> pocket,List<Step> steps,int unplanned,Divider suggestion,Divider modeled,
               boolean partial,boolean open,boolean refill,int pockets,List<Line> lines,List<DrainShape.Face> faces) {
            this(survey,pocket,steps,unplanned,suggestion,modeled,partial,open,refill,pockets,lines,faces,null);
        }
    }
    private record Immediate(Spot spot,SpongeSearch.Plan drain,int removed,Set<BlockPos> now) {}
    private record Split(Divider wall, Set<BlockPos> pocket) {}
    private record Lane(boolean xAxis, int across, double y, boolean open) {}

    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed) {
        return plan(map,placements,heights,proposed,null);
    }
    static Result plan(WaterSurvey.MapView map,List<Spot> placements,Map<BlockPos,Float> heights,Divider proposed,Drainage.Data data) {
        int pockets=components(map.water());
        Split split = proposed == null || pockets!=1 ? null : split(map, proposed.xAxis, proposed.at);
        Set<BlockPos> pocket = split == null ? map.water() : split.pocket;
        Set<BlockPos> wall = split == null ? Set.of() : split.wall.blocks;
        Set<BlockPos> remaining = new HashSet<>(pocket);
        var drainage=data==null?null:new Drainage(map,pocket,wall,data);
        int natural=0;
        // Flow predicted to decay is still wet now, and may consume the very first
        // sponge's vanilla absorption cap. Only remove it after that physical search.
        var used = new HashSet<BlockPos>();
        // Keep all verified placements available. The first bounded sample makes the
        // main greedy pass cheap; if it misses the last few sources, widen locally.
        var candidates=new ArrayList<>(placements.subList(0,Math.min(MAX_SPOTS,placements.size())));
        var considered=new HashSet<>(candidates);
        var steps = new ArrayList<Step>();
        boolean refill = false, renewalRisk=false;
        boolean open = !Collections.disjoint(pocket, map.open());
        // A later click can occur after water has flowed back. Its outline is a route, not a promise.
        // Each candidate is used only once. Continue through the bounded sample instead
        // of stopping after eight placements and leaving a nearly finished room uncounted.
        for (int i = 0; i < Math.min(MAX_STEPS,placements.size()) && !remaining.isEmpty(); i++) {
            Step best = null;
            var shortlist=new ArrayList<Immediate>();
            int mostSources=0;
            for (var spot : candidates) {
                interrupted();
                if (used.contains(spot.pos) || wall.contains(spot.pos) || wall.contains(spot.support)) continue;
                if (pocket.contains(spot.support) && !remaining.contains(spot.support)
                        && map.cell(spot.support) != SpongeSearch.Cell.WATERLOGGED) continue;
                if (!remaining.contains(spot.pos) && Arrays.stream(SIDES).noneMatch(s -> remaining.contains(spot.pos.relative(s)))) continue;
                var search = new SpongeSearch(spot.pos, p -> {
                    if (remaining.contains(p)) return map.cell(p);
                    if (wall.contains(p) || used.contains(p) || pocket.contains(p)) return SpongeSearch.Cell.DRY;
                    // If the sponge could reach water outside this survey, don't count made-up blocks.
                    var c = map.cell(p);
                    return c.absorbable() ? SpongeSearch.Cell.UNKNOWN : c;
                });
                while (search.result() == null) search.advance(128);
                var drain = search.result();
                int removed = drain.absorbed().size() + (remaining.contains(spot.pos) ? 1 : 0);
                if (removed == 0) continue;
                if(drainage!=null) {
                    var now=new HashSet<>(drain.absorbed());if(remaining.contains(spot.pos))now.add(spot.pos);
                    int n=drainage.sourcesIn(now);
                    if(n==0||n<mostSources) continue;
                    if(n>mostSources){shortlist.clear();mostSources=n;}
                    shortlist.add(new Immediate(spot,drain,removed,Set.copyOf(now)));
                } else {
                    var option=new Step(spot,drain,removed);
                    if(best==null||better(option,best,i==0,open?-1:remaining.size()))best=option;
                }
            }
            if(drainage!=null) {
                // Source count dominates the ranking; reserve the expensive whole-pocket
                // flow forecast for the strongest immediate candidates instead of every
                // water cell. A wide sample still covers the whole selected basin.
                shortlist.sort(Comparator.comparingInt((Immediate v)->v.drain().sheltered()).reversed()
                        .thenComparing(Comparator.comparingInt(Immediate::removed).reversed())
                        .thenComparing(v->!v.spot().inReach()));
                for(var candidate:shortlist.subList(0,Math.min(shortlist.size(),24))) {
                    interrupted();
                    var effect=drainage.after(remaining,candidate.now(),used,candidate.spot().pos());
                    var drain=candidate.drain();
                    var risk=new HashSet<>(drain.edges());risk.retainAll(effect.risky());
                    var actual=new SpongeSearch.Plan(drain.placement(),drain.absorbed(),Set.copyOf(risk),
                            effect.uncertain()?drain.uncertainEdges():0,drain.partial());
                    var option=new Step(candidate.spot(),actual,candidate.removed(),effect.sources(),effect.settling(),
                            effect.refill(),!effect.renewed().isEmpty(),effect.risky(),effect.renewed());
                    if(best==null||betterSource(option,best,i==0))best=option;
                }
            }
            if (best == null) {
                var more=new ArrayList<Spot>();
                for(var spot:placements) {
                    if(considered.contains(spot)||used.contains(spot.pos())||wall.contains(spot.pos()))continue;
                    // Search origins only in/adjacent to the still-planned water.
                    if(!remaining.contains(spot.pos())&&Arrays.stream(SIDES).noneMatch(side->remaining.contains(spot.pos().relative(side))))continue;
                    more.add(spot);
                    if(more.size()>=MAX_SPOTS)break;
                }
                if(more.isEmpty())break;
                candidates.clear();candidates.addAll(more);considered.addAll(more);i--;continue;
            }
            steps.add(best);
            remaining.remove(best.spot.pos); remaining.removeAll(best.drain.absorbed());
            remaining.removeAll(best.settling); natural+=best.settling.size();
            used.add(best.spot.pos);
            if(candidates.size()<=MAX_SPOTS && considered.size()>MAX_SPOTS) {
                candidates.clear(); candidates.addAll(placements.subList(0,Math.min(MAX_SPOTS,placements.size())));
                considered.clear(); considered.addAll(candidates);
            }
            refill |= best.refill; renewalRisk|=best.renewalRisk;
        }
        if(drainage!=null && steps.isEmpty()) {
            var settled=drainage.settlingBefore(remaining);natural=settled.size();remaining.removeAll(settled);
        }
        boolean partial = map.seed() == null || !Collections.disjoint(pocket, map.blind())
                || !map.unseenHistory().isEmpty() || !Collections.disjoint(map.bridges(),map.blind())
                || pocket.isEmpty() && !map.blind().isEmpty() || drainage!=null && drainage.unknownFeed();
        Divider suggestion = null;
        if ((drainage==null || drainage.sources().size()>1) && pockets==1 && split == null && (open || !steps.isEmpty() && (steps.size() > 1 || !remaining.isEmpty()) || steps.isEmpty() && pocket.size() > 64))
            suggestion = suggest(map);
        return new Result(map, pocket, List.copyOf(steps), remaining.size(), suggestion,
                split == null ? null : split.wall, partial, open, refill, split==null?pockets:1, outline(pocket, map.open(), heights),
                steps.isEmpty() ? List.of() : DrainShape.mesh(steps.getFirst().drain(),pocket,heights),
                drainage==null?null:new Drainage.Summary(drainage.sources().size(),pocket.size()-drainage.sources().size(),natural,
                        drainage.sourcesIn(remaining),drainage.unknownFeed(),renewalRisk));
    }

    /** A server-confirmed placement consumes the already computed step. No search. */
    static Result advance(Result old,Map<BlockPos,Float> heights) {
        if(old.steps().isEmpty())return old;
        var step=old.steps().getFirst();var remaining=new HashSet<>(old.pocket());
        remaining.remove(step.spot().pos());remaining.removeAll(step.drain().absorbed());remaining.removeAll(step.settling());
        var steps=List.copyOf(old.steps().subList(1,old.steps().size()));
        var d=old.drainage();
        if(d!=null) {
            int src=Math.max(0,d.sources()-step.sources());
            d=new Drainage.Summary(src,Math.max(0,remaining.size()-src),Math.max(0,d.natural()-step.settling().size()),
                    d.unplannedSources(),d.unknownFeed(),d.renewalRisk());
        }
        return new Result(old.survey(),Set.copyOf(remaining),steps,old.unplanned(),old.suggestion(),old.modeled(),
                old.partial(),old.open(),old.refill(),components(remaining),outline(remaining,old.survey().open(),heights),
                steps.isEmpty()?List.of():DrainShape.mesh(steps.getFirst().drain(),remaining,heights),d);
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

    private static boolean betterSource(Step a,Step b,boolean first) {
        if(a.sources()!=b.sources())return a.sources()>b.sources();
        if(a.refill()!=b.refill())return !a.refill();
        if(a.totalDry()!=b.totalDry())return a.totalDry()>b.totalDry();
        if(first&&a.spot().inReach()!=b.spot().inReach())return a.spot().inReach();
        return better(a,b,first,-1);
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
                    if (map.cell(n) == SpongeSearch.Cell.WATERLOGGED || wall.size() >= 16 && !wall.contains(n)) return null;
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
