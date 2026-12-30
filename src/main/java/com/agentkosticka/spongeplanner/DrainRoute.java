package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.concurrent.CancellationException;

/** Works on an immutable survey. This class never calls into a level. */
final class DrainRoute {
    static final int MAX_SPOTS = 56, MAX_STEPS = MAX_SPOTS;
    static final Direction[] SIDES = Direction.values();

    record Spot(BlockPos pos, BlockPos support, Vec3 hit, boolean inReach) {
        Spot(BlockPos pos, BlockPos support, boolean inReach) {
            this(pos,support,Vec3.atCenterOf(support).lerp(Vec3.atCenterOf(pos),.5),inReach);
        }
    }
    record Step(Spot spot, SpongeSearch.Plan drain, int removed) {}
    record Divider(boolean xAxis, int at, Set<BlockPos> blocks) {}
    record Line(boolean alongX, int across, int from, int to, double y, boolean open) {}
    record Result(WaterSurvey.MapView survey, Set<BlockPos> pocket, List<Step> steps, int unplanned,
                  Divider suggestion, Divider modeled, boolean partial, boolean open, boolean refill, int pockets, List<Line> lines, List<DrainShape.Face> faces) {}
    private record Split(Divider wall, Set<BlockPos> pocket) {}
    private record Lane(boolean xAxis, int across, double y, boolean open) {}

    static Result plan(WaterSurvey.MapView map, List<Spot> placements, Map<BlockPos, Float> heights, Divider proposed) {
        int pockets=components(map.water());
        Split split = proposed == null || pockets!=1 ? null : split(map, proposed.xAxis, proposed.at);
        Set<BlockPos> pocket = split == null ? map.water() : split.pocket;
        Set<BlockPos> wall = split == null ? Set.of() : split.wall.blocks;
        Set<BlockPos> remaining = new HashSet<>(pocket);
        var used = new HashSet<BlockPos>();
        var steps = new ArrayList<Step>();
        boolean refill = false;
        boolean open = !Collections.disjoint(pocket, map.open());
        // A later click can occur after water has flowed back. Its outline is a route, not a promise.
        // Each candidate is used only once. Continue through the bounded sample instead
        // of stopping after eight placements and leaving a nearly finished room uncounted.
        for (int i = 0; i < Math.min(MAX_STEPS,placements.size()) && !remaining.isEmpty(); i++) {
            Step best = null;
            for (var spot : placements) {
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
                Step option = new Step(spot, drain, removed);
                if (best == null || better(option,best,i==0,open?-1:remaining.size())) best = option;
            }
            if (best == null) break;
            steps.add(best);
            remaining.remove(best.spot.pos); remaining.removeAll(best.drain.absorbed());
            used.add(best.spot.pos);
            refill |= !best.drain.edges().isEmpty() || best.drain.uncertainEdges() > 0;
        }
        boolean partial = map.seed() == null || !Collections.disjoint(pocket, map.blind())
                || !map.unseenHistory().isEmpty() || !Collections.disjoint(map.bridges(),map.blind())
                || pocket.isEmpty() && !map.blind().isEmpty();
        Divider suggestion = null;
        if (pockets==1 && split == null && (open || !steps.isEmpty() && (steps.size() > 1 || !remaining.isEmpty()) || steps.isEmpty() && pocket.size() > 64))
            suggestion = suggest(map);
        return new Result(map, pocket, List.copyOf(steps), remaining.size(), suggestion,
                split == null ? null : split.wall, partial, open, refill, split==null?pockets:1, outline(pocket, map.open(), heights),
                steps.isEmpty() ? List.of() : DrainShape.mesh(steps.getFirst().drain(),pocket,heights));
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

    static List<Spot> sample(List<Spot> valid, Vec3 eye, BlockPos seed, Set<BlockPos> water) {
        if (valid.size()<=MAX_SPOTS) return List.copyOf(valid);
        Comparator<Spot> order=Comparator.comparingInt((Spot s)->s.pos.getX())
                .thenComparingInt(s->s.pos.getZ()).thenComparingInt(s->s.pos.getY());
        var sorted=valid.stream().sorted(order).toList();
        var sample=new LinkedHashSet<Spot>();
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
        for(int i=0;i<slots;i++) sample.add(sorted.get((int)((long)i*(sorted.size()-1)/(slots-1))));
        return List.copyOf(sample);
    }

    private static void interrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static Divider suggest(WaterSurvey.MapView map) {
        Divider best = null; double bestCost = Double.POSITIVE_INFINITY;
        for (boolean xAxis : new boolean[]{true, false}) {
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (var p : map.water()) { int k = coordinate(p, xAxis); min = Math.min(min,k); max = Math.max(max,k); }
            for (int k = min+1; k < max; k++) {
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
