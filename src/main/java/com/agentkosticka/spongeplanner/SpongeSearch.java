package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** An incremental look at one placement. Each work unit inspects at most one cell. */
final class SpongeSearch {
    static final int RANGE = 6, CAP = 64;
    enum Cell {
        DRY, OPEN_WATER, THIN_FLOW, WATERLOGGED, PLANT, UNKNOWN;
        boolean absorbable() { return this != DRY && this != UNKNOWN; }
        boolean canEnterFrom(Direction side) {
            return this == OPEN_WATER || this == PLANT || this == THIN_FLOW && side == Direction.UP;
        }
    }

    record Plan(BlockPos placement, List<BlockPos> absorbed, Set<BlockPos> edges, int uncertainEdges, boolean partial) {
        int sheltered() { return absorbed.size() - edges.size() - uncertainEdges; }

        boolean beats(Plan other) {
            if (other == null) return true;
            if (sheltered() != other.sheltered()) return sheltered() > other.sheltered();
            if (absorbed.size() != other.absorbed.size()) return absorbed.size() > other.absorbed.size();
            return !partial && other.partial;
        }
    }

    // Direction order decides which cells the game takes when a pool exceeds its cap.
    private static final Direction[] DIRECTIONS = Direction.values();
    // A lower neighbor cannot flow uphill into a drained cell.
    private static final Direction[] FEEDERS = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    private record Node(BlockPos pos, int distance) {}
    private final BlockPos origin;
    private final Function<BlockPos, Cell> sample;
    private final Set<BlockPos> taken = new LinkedHashSet<>(), edges = new HashSet<>();
    private final List<BlockPos> opened = new ArrayList<>();
    private final Pass outer;
    private Pass neighborPass;
    private boolean partial;
    private int edgeCell, edgeSide, uncertainEdges;
    private boolean uncertainFeeder;
    private Plan result;

    SpongeSearch(BlockPos origin, Function<BlockPos, Cell> sample) {
        this.origin = origin.immutable();
        this.sample = sample;
        outer = new Pass(this.origin);
    }

    private static final class Pass {
        final Set<BlockPos> seen = new HashSet<>();
        final ArrayDeque<Node> pending = new ArrayDeque<>();
        int count;

        Pass(BlockPos origin) {
            seen.add(origin);
            enqueue(origin, 1);
        }

        void enqueue(BlockPos from, int distance) {
            for (Direction side : DIRECTIONS) {
                BlockPos p = from.relative(side);
                if (seen.add(p)) pending.addLast(new Node(p, distance));
            }
        }

        boolean active() { return !pending.isEmpty() && count < CAP; }
    }

    int advance(int budget) {
        int work = 0;
        while (work < budget && result == null) {
            if (neighborPass != null && !neighborPass.active()) neighborPass = null;
            Pass pass = neighborPass == null ? outer : neighborPass;
            if (pass.active()) {
                Node next = pass.pending.removeFirst();
                // A completed removal is dry even when the real block below the preview remains water.
                Cell cell = taken.contains(next.pos) ? Cell.DRY : sample.apply(next.pos);
                work++;
                if (cell == Cell.UNKNOWN) partial = true;
                if (!cell.absorbable()) continue;
                taken.add(next.pos);
                pass.count++;
                if (cell != Cell.WATERLOGGED) opened.add(next.pos);
                if (next.distance < RANGE && pass.count < CAP) pass.enqueue(next.pos, next.distance + 1);
                // On manual placement the first drainage notifies the still-dry sponge.
                // Its neighbor update runs a second traversal before the outer one resumes.
                // Further updates during that inner traversal are queued until it returns.
                if (pass == outer && pass.count == 1) neighborPass = new Pass(origin);
            } else if (edgeCell < opened.size()) {
                BlockPos here = opened.get(edgeCell);
                Direction side = FEEDERS[edgeSide++];
                BlockPos p = here.relative(side);
                if (!taken.contains(p) && !p.equals(origin)) {
                    Cell adjacent = sample.apply(p);
                    if (adjacent == Cell.UNKNOWN || adjacent == Cell.WATERLOGGED) {
                        partial = true;
                        uncertainFeeder = true;
                    }
                    if (adjacent.canEnterFrom(side)) {
                        edges.add(here);
                        edgeSide = FEEDERS.length;
                    }
                }
                work++;
                if (edgeSide == FEEDERS.length) {
                    if (uncertainFeeder && !edges.contains(here)) uncertainEdges++;
                    uncertainFeeder = false;
                    edgeSide = 0;
                    edgeCell++;
                }
            } else {
                result = new Plan(origin, List.copyOf(taken), Set.copyOf(edges), uncertainEdges, partial);
            }
        }
        return work;
    }

    Plan result() { return result; }
}
