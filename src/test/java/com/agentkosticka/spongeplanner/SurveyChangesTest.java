package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SurveyChangesTest {
    final BlockPos pool=new BlockPos(2,70,-3), separate=new BlockPos(11,70,2);
    @Test void noMovementOrUnrelatedWritesCanTriggerAReplan() {
        var changes=new SurveyChanges<String>(); changes.observe(pool,"water");
        var reads=new AtomicInteger();
        for(int i=0;i<500;i++) {
            changes.note(separate);
            assertFalse(changes.advance(32,p->{reads.incrementAndGet();return "water";},p->false));
        }
        assertEquals(0,reads.get()); assertFalse(changes.pending());
    }
    @Test void duplicateAndRevertedWritesAreNotMaterialChanges() {
        var changes=new SurveyChanges<String>(); changes.observe(pool,"water");
        changes.note(pool); changes.note(pool);
        assertFalse(changes.advance(8,p->"water",p->true));
        assertFalse(changes.pending());
        changes.note(pool);
        assertTrue(changes.advance(8,p->"wet sponge",p->true));
        changes.note(pool);
        assertFalse(changes.advance(8,p->"wet sponge",p->true));
    }
    @Test void hiddenAndUnloadedChangesWaitForSightAndNeverInventState() {
        var changes=new SurveyChanges<String>(); changes.observe(pool,"water"); changes.note(pool);
        assertFalse(changes.advance(8,p->null,p->true)); assertTrue(changes.pending());
        assertFalse(changes.advance(8,p->"air",p->false)); assertTrue(changes.pending()); assertTrue(changes.hasUnverified());
        assertTrue(changes.advance(8,p->"air",p->true)); assertFalse(changes.pending()); assertFalse(changes.hasUnverified());
    }
    @Test void visualPropertyChangesUpdateTheJournalButNotThePlan() {
        var changes=new SurveyChanges<String>(); changes.observe(pool,"lamp off"); changes.note(pool);
        assertFalse(changes.advance(8,Long.MAX_VALUE,p->"lamp on",p->true,(p,state)->false));
        changes.note(pool);
        assertFalse(changes.advance(8,p->"lamp on",p->true));
    }
    @Test void anUnknownFrontierCanChangeWithoutDisclosingAHiddenState() {
        var changes=new SurveyChanges<String>(); changes.frontier(pool);
        assertFalse(changes.pending()); // Walking to an unknown frontier alone did not change it.
        changes.note(pool);
        assertFalse(changes.advance(8,p->"water",p->false)); assertTrue(changes.pending());
        assertTrue(changes.advance(8,p->"water",p->true)); assertFalse(changes.pending());
    }
    @Test void chunkReloadOnlyChecksPreviouslyObservedPositions() {
        var changes=new SurveyChanges<String>(); changes.observe(pool,"water"); changes.observe(separate,"water");
        changes.chunk(0,-1); var seen=new HashSet<BlockPos>();
        assertTrue(changes.advance(8,p->{seen.add(p);return "air";},p->true));
        assertEquals(Set.of(pool),seen);
        changes.note(pool); changes.retain(p->p.equals(separate));
        assertFalse(changes.pending());
    }
}
