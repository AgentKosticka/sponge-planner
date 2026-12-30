package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HudFeedbackTest {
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
    @Test void routeShowsOnlyCounts() {
        var rows=HudFeedback.areaRows(sample(false,false,false,false),false,false);
        assertEquals(List.of("area.sponges_needed","area.header"),keys(rows));
        assertEquals(1,args(rows,"area.sponges_needed")[0]);
        assertEquals(2,args(rows,"area.header")[0]);
    }

    @Test void refillAndRefreshAddNoExtraRows() {
        var rows=HudFeedback.areaRows(sample(true,true,false,false),true,true);
        assertEquals(List.of("area.sponges_planned","area.projected"),keys(rows));
    }

    @Test void noTargetMeansNoCoordinates() {
        assertTrue(HudFeedback.areaRows(null,false,false).isEmpty());
        assertEquals(List.of("area.sponges_needed","area.header"),
                keys(HudFeedback.areaRows(sample(false,false,false,true),false,false)));
        assertEquals(List.of("area.sponges_needed","area.hypothetical"),
                keys(HudFeedback.areaRows(sample(false,false,true,false),false,false)));
    }
}
