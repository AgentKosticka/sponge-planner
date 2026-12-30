package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RouteDisplayTest {
    private static DrainRoute.Result route(int n,int uncovered,boolean partial,boolean open,boolean refill) {
        var steps=new ArrayList<DrainRoute.Step>();
        for(int i=0;i<n;i++) {
            var p=new BlockPos(i,0,0);
            steps.add(new DrainRoute.Step(new DrainRoute.Spot(p,p.below(),true),null,1));
        }
        return new DrainRoute.Result(null,Set.of(),List.copyOf(steps),uncovered,null,null,partial,open,refill,1,List.of(),List.of());
    }
    @Test void completeOneAndZeroSiteRoutesHaveAnEstimate() {
        assertEquals("area.sponges_needed",RouteDisplay.countKey(route(1,0,false,false,false),false));
        assertEquals("area.sponges_needed",RouteDisplay.countKey(route(0,0,false,false,false),false));
    }
    @Test void uncertaintyNeverClaimsACompleteSpongeRequirement() {
        for(var r:List.of(route(8,3,false,false,false),route(1,0,true,false,false),
                route(1,0,false,true,false),route(2,0,false,false,true)))
            assertEquals("area.sponges_planned",RouteDisplay.countKey(r,false));
        assertEquals("area.sponges_planned",RouteDisplay.countKey(route(1,0,false,false,false),true));
    }
    @Test void plannerContinuesPastEightWhenKnownResidualPocketsCanBeDrained() {
        // A selected connected body may split into many single-cell remains after drainage.
        var water=new HashSet<BlockPos>(); var cells=new HashMap<BlockPos,SpongeSearch.Cell>(); var spots=new ArrayList<DrainRoute.Spot>();
        for(int i=0;i<12;i++) {
            var p=new BlockPos(i*2,0,0); water.add(p); cells.put(p,SpongeSearch.Cell.OPEN_WATER);
            for(var side:net.minecraft.core.Direction.values()) cells.putIfAbsent(p.relative(side),SpongeSearch.Cell.DRY);
            spots.add(new DrainRoute.Spot(p,p.below(),true));
        }
        var map=new WaterSurvey.MapView(BlockPos.ZERO,Set.copyOf(water),Map.copyOf(cells),Set.of(),Set.of(),Set.of(),Set.of(),Set.of());
        var route=DrainRoute.plan(map,spots,Map.of(),null);
        assertEquals(12,route.steps().size()); assertEquals(0,route.unplanned());
        assertEquals(route.steps(),RouteDisplay.marked(route,true));
    }
    @Test void allSitesAreMarkedInTheirOriginalOrderWithoutASecondCap() {
        var r=route(DrainRoute.MAX_STEPS,2,false,false,false);
        assertEquals(r.steps(),RouteDisplay.marked(r,true));
        assertEquals(List.of(r.steps().getFirst()),RouteDisplay.marked(r,false));
        assertTrue(RouteDisplay.marked(route(0,0,false,false,false),false).isEmpty());
        var glyphs=new HashSet<Integer>();
        for(int order=1;order<=DrainRoute.MAX_STEPS;order++) {
            int combined=0;for(int d=0;d<RouteDisplay.digits(order);d++) {
                int mask=0; for(int i=0;i<7;i++) if(RouteDisplay.segment(RouteDisplay.digit(order,d),i)) mask|=1<<i;
                assertNotEquals(0,mask);combined=(combined<<7)|mask;
            }
            assertTrue(glyphs.add(combined),"two routes share a digit pattern");
        }
    }
}
