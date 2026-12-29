package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.*;
import java.util.function.Function;

/** One component, measured from the player, with a one-cell ring of observed neighbors. */
final class WaterSurvey {
    static final int CAP = 768;
    private static final Direction[] SIDES = Direction.values();

    record MapView(BlockPos seed, Set<BlockPos> water, Map<BlockPos, SpongeSearch.Cell> cells,
                   Set<BlockPos> open, Set<BlockPos> blind) {
        SpongeSearch.Cell cell(BlockPos p) { return cells.getOrDefault(p, SpongeSearch.Cell.UNKNOWN); }
    }

    private final BlockPos anchor;
    private final int radius, cap;
    private final Function<BlockPos, SpongeSearch.Cell> view;
    private final Iterator<BlockPos> starts;
    private final Map<BlockPos, SpongeSearch.Cell> cells = new HashMap<>();
    private final Set<BlockPos> wet = new LinkedHashSet<>(), open = new HashSet<>(), blind = new HashSet<>();
    private final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
    private BlockPos seed, from;
    private int face;
    private MapView result;

    WaterSurvey(BlockPos anchor, int radius, int cap, List<BlockPos> starts, Function<BlockPos, SpongeSearch.Cell> view) {
        this.anchor = anchor; this.radius = radius; this.cap = cap; this.starts = starts.iterator(); this.view = view;
    }

    int advance(int budget) {
        int work = 0;
        while (result == null && work < budget) {
            if (seed == null && starts.hasNext()) {
                var p = starts.next();
                var cell = cells.computeIfAbsent(p, view);
                if (within(p) && cell.absorbable()) { seed = p; wet.add(p); queue.add(p); }
                else if (cell == SpongeSearch.Cell.UNKNOWN) blind.add(p);
                work++;
                continue;
            }
            if (from == null) from = queue.pollFirst();
            if (from == null) {
                result = new MapView(seed == null ? anchor : seed,
                        Collections.unmodifiableSet(wet), Collections.unmodifiableMap(cells),
                        Collections.unmodifiableSet(open), Collections.unmodifiableSet(blind));
                continue;
            }
            BlockPos p = from.relative(SIDES[face++]);
            var cell = cells.computeIfAbsent(p, view);
            if (cell == SpongeSearch.Cell.UNKNOWN) blind.add(from);
            else if (cell.absorbable() && !wet.contains(p)) {
                if (!within(p) || wet.size() >= cap) open.add(from);
                else { wet.add(p); queue.addLast(p); }
            }
            if (face == SIDES.length) { face = 0; from = null; }
            work++;
        }
        return work;
    }

    private boolean within(BlockPos p) {
        return Math.abs(p.getX()-anchor.getX()) <= radius && Math.abs(p.getY()-anchor.getY()) <= radius
                && Math.abs(p.getZ()-anchor.getZ()) <= radius;
    }

    MapView result() { return result; }
}
