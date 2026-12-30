package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HudFeedbackTest {
    private static final Component KEY=Component.literal("J"),SHIFT=Component.literal("Shift");
    private static List<String> keys(List<HudPanel.Row> rows) {
        return rows.stream().map(row->((TranslatableContents)row.text().getContents()).getKey().substring("sponge-planner.".length())).toList();
    }
    private static Object[] args(List<HudPanel.Row> rows,String key) {
        return rows.stream().map(row->(TranslatableContents)row.text().getContents())
                .filter(c->c.getKey().equals("sponge-planner."+key)).findFirst().orElseThrow().getArgs();
    }
    private static DrainRoute.Result sample(boolean partial,boolean refill,boolean withDivider,boolean empty) {
        var p=BlockPos.ZERO;
        var spot=new DrainRoute.Spot(p,p.below(),true);
        var plan=new SpongeSearch.Plan(p,List.of(p.east()),Set.of(),0,partial);
        var divider=new DrainRoute.Divider(true,4,Set.of(p.east(4)));
        return new DrainRoute.Result(null,empty?Set.of():Set.of(p,p.east()),empty?List.of():List.of(new DrainRoute.Step(spot,plan,2)),0,
                divider,withDivider?divider:null,partial,false,refill,1,List.of(),List.of());
    }
    @Test void boundSurveyShortcutAppearsWithNoTargetAndNeutralBetterPlacement() {
        var rows=HudFeedback.spotRows(null,false,KEY,true);
        assertEquals(List.of("area.prompt"),keys(rows));
        assertEquals(KEY,args(rows,"area.prompt")[0]);
        var plan=new SpongeSearch.Plan(BlockPos.ZERO,List.of(BlockPos.ZERO.east()),Set.of(),0,true);
        rows=HudFeedback.spotRows(plan,true,KEY,true);
        assertEquals(List.of("spot.better","counts","area.unknown_blocks","area.prompt"),keys(rows));
        assertEquals(1,args(rows,"counts")[0]);
        assertEquals(List.of("counts","area.unknown_blocks","area.prompt"),keys(HudFeedback.spotRows(plan,false,KEY,true)));
        assertEquals(List.of("area.bind"),keys(HudFeedback.spotRows(null,false,KEY,false)));
    }
    @Test void pinnedAreaUsesCountsAndKeepsClearShortcutEvenWithDividerSuggestion() {
        var rows=HudFeedback.areaRows(sample(false,false,false,false),false,false,false,false,false,false,true,KEY,SHIFT,true);
        assertEquals(List.of("area.header","area.sponges_needed","area.next_drain","area.try_divider","area.clear"),keys(rows));
        assertEquals(2,args(rows,"area.next_drain")[0]);
        assertEquals(KEY,args(rows,"area.clear")[0]);
        var trial=HudFeedback.areaRows(sample(false,false,true,false),false,false,false,false,false,false,true,KEY,SHIFT,true);
        assertEquals(List.of("area.hypothetical","area.sponges_needed","area.wall_one","area.next_drain","area.live","area.clear"),keys(trial));
    }
    @Test void projectedAndRefreshingRoutesKeepTheirCountsWithoutClaimingLiveWater() {
        var route=sample(true,true,false,false);
        var rows=HudFeedback.areaRows(route,true,true,true,true,false,false,true,KEY,SHIFT,true);
        assertTrue(keys(rows).containsAll(List.of("area.projected","area.sponges_planned","area.next_drain","area.remembered","area.refill_notice","area.clear")));
        assertFalse(keys(rows).contains("area.scanning")); assertFalse(keys(rows).contains("area.water_settling"));
        assertEquals(2,args(rows,"area.projected")[0]); assertEquals(1,args(rows,"area.sponges_planned")[0]);
        var empty=HudFeedback.areaRows(sample(false,false,false,true),false,false,true,true,false,false,false,KEY,SHIFT,true);
        assertTrue(keys(empty).contains("area.water_settling")); assertFalse(keys(empty).contains("area.dry"));
        var unavailable=HudFeedback.areaRows(route,false,true,false,false,false,true,true,KEY,SHIFT,true);
        assertEquals(List.of("area.unavailable","area.clear"),keys(unavailable));
    }
}
