package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.agentkosticka.spongeplanner.SpongeSearch.Cell.*;
import static org.junit.jupiter.api.Assertions.*;

final class SpongeSearchTest {
    static final BlockPos O = BlockPos.ZERO;
    static SpongeSearch.Plan run(BlockPos start, Function<BlockPos, SpongeSearch.Cell> view) {
        var search = new SpongeSearch(start, view);
        for (int i = 0; i < 2000 && search.result() == null; i++) search.advance(1);
        assertNotNull(search.result(), "candidate did not settle");
        return search.result();
    }

    @Test void aimingHintFollowsTheScreenNotWorldAxes() {
        assertEquals("aim.there", Overlay.aimKey(0, 0));
        assertEquals("aim.left", Overlay.aimKey(-1, .1));
        assertEquals("aim.right", Overlay.aimKey(1, -.1));
        assertEquals("aim.up", Overlay.aimKey(.1, 1));
        assertEquals("aim.down", Overlay.aimKey(-.1, -1));
        assertEquals("aim.up_left", Overlay.aimKey(-1, 1));
        assertEquals("aim.down_right", Overlay.aimKey(1, -1));
    }

    @Test void sealedRoomDrainsWithoutRefill() {
        var cells = List.of(O.east(), O.east(2), O.east(2).north(), O.east().above());
        var plan = run(O, p -> cells.contains(p) ? OPEN_WATER : DRY);
        assertEquals(new HashSet<>(cells), new HashSet<>(plan.absorbed()));
        assertTrue(plan.edges().isEmpty()); assertFalse(plan.partial());
    }

    @Test void staysOnConnectedFacesAndStopsAtSixSteps() {
        var pool = new HashMap<BlockPos, SpongeSearch.Cell>();
        for (int i = 1; i <= 8; i++) pool.put(O.east(i), OPEN_WATER);
        pool.put(O.west().above(), OPEN_WATER);
        var plan = run(O, p -> pool.getOrDefault(p, DRY));
        assertEquals(6, plan.absorbed().size());
        assertEquals(java.util.Set.of(O.east(6)), plan.edges());
        assertFalse(plan.absorbed().contains(O.east(7)));
        assertFalse(plan.absorbed().contains(O.west().above()));
    }

    @Test void rootIsReplacedNotCountedAndDoesNotRefill() {
        var plan = run(O, p -> p.equals(O) || p.equals(O.east()) ? OPEN_WATER : DRY);
        assertEquals(List.of(O.east()), plan.absorbed()); assertTrue(plan.edges().isEmpty());
    }

    @Test void densePoolReentersBeforeTheSpongeTurnsWet() {
        var plan = run(O, p -> OPEN_WATER);
        assertEquals(118, plan.absorbed().size());
        assertEquals(List.of(O.below(), O.above(), O.north(), O.south(), O.west(), O.east()), plan.absorbed().subList(0, 6));
        assertEquals(118, new HashSet<>(plan.absorbed()).size());
    }

    @Test void unknownIsNotAnInvisibleWaterDetector() {
        var points = new ArrayList<BlockPos>();
        var plan = run(O, p -> {
            points.add(p);
            if (p.equals(O.east())) return UNKNOWN;
            if (p.equals(O.east(2))) fail("traversed an unseen cell");
            return p.equals(O.north()) ? OPEN_WATER : DRY;
        });
        assertTrue(plan.partial()); assertEquals(List.of(O.north()), plan.absorbed());
    }

    @Test void drainsWaterloggedBlocksWithoutMarkingTheirSolidAsEmpty() {
        var pool = new HashMap<BlockPos, SpongeSearch.Cell>();
        for (int i = 1; i <= 5; i++) pool.put(O.east(i), OPEN_WATER);
        pool.put(O.east(6), WATERLOGGED); pool.put(O.east(7), OPEN_WATER);
        var plan = run(O, p -> pool.getOrDefault(p, DRY));
        assertEquals(6, plan.absorbed().size());
        assertFalse(plan.edges().contains(O.east(6)));
    }

    @Test void thinFlowCanFallButCannotSpreadAnotherBlockSideways() {
        var pool = new HashMap<BlockPos, SpongeSearch.Cell>();
        for (int i = 1; i <= 6; i++) pool.put(O.east(i), OPEN_WATER);
        pool.put(O.east(7), THIN_FLOW);
        pool.put(O.east(6).below(), OPEN_WATER);
        assertTrue(run(O, p -> pool.getOrDefault(p, DRY)).edges().isEmpty());
        pool.put(O.east(6).above(), THIN_FLOW);
        assertEquals(java.util.Set.of(O.east(6)), run(O, p -> pool.getOrDefault(p, DRY)).edges());
    }

    @Test void rankRewardsWaterWithoutAnOpenEdgeAndKeepsAimOnTies() {
        var drained = List.of(O.east(), O.north(), O.south());
        var exposed = new SpongeSearch.Plan(O, drained, java.util.Set.of(O.east(), O.north()), 0, false);
        var sheltered = new SpongeSearch.Plan(O.west(), drained.subList(0, 2), java.util.Set.of(), 0, false);
        assertTrue(sheltered.beats(exposed)); assertFalse(exposed.beats(sheltered)); assertFalse(sheltered.beats(sheltered));
    }

    @Test void missingFeedersDoNotImproveTheRanking() {
        var ambiguous = new HashMap<BlockPos, SpongeSearch.Cell>();
        for (int i = 1; i <= 6; i++) ambiguous.put(O.east(i), OPEN_WATER);
        ambiguous.put(O.east(6).east(), UNKNOWN);
        // Cannot see one of the side faces of two more opened cells.
        ambiguous.put(O.east(3).north(), UNKNOWN);
        ambiguous.put(O.east(4).north(), UNKNOWN);
        var partial = run(O, p -> ambiguous.getOrDefault(p, DRY));
        assertEquals(6, partial.absorbed().size());
        assertEquals(3, partial.sheltered());
        var clear = run(O, p -> List.of(O.west(), O.west(2), O.west(3), O.west(4)).contains(p) ? OPEN_WATER : DRY);
        assertTrue(clear.beats(partial));
        ambiguous.put(O.east(7), OPEN_WATER);
        assertEquals(3, run(O, p -> ambiguous.getOrDefault(p, DRY)).sheltered());
    }

    @Test void slicingWorkBudgetsAlsoBoundsSampling() {
        var reads = new AtomicInteger();
        var search = new SpongeSearch(O, p -> { reads.incrementAndGet(); return OPEN_WATER; });
        int steps = 0;
        while (search.result() == null && steps++ < 2000) {
            int before = reads.get(); assertTrue(search.advance(3) <= 3); assertTrue(reads.get() - before <= 3);
        }
        assertNotNull(search.result()); assertEquals(run(O, p -> OPEN_WATER), search.result());
    }
}
