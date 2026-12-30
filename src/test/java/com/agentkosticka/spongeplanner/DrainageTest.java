package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import java.util.*;
import static com.agentkosticka.spongeplanner.SpongeSearch.Cell.*;
import static org.junit.jupiter.api.Assertions.*;

class DrainageTest {
    private static final Drainage.Cell FLOW=new Drainage.Cell(false,false,5,false,63);
    private static final Drainage.Cell FALL=new Drainage.Cell(false,true,8,false,63);
    private static final Drainage.Cell SOURCE=new Drainage.Cell(true,false,8,false,63);
    private static final Drainage.Cell FLOOR=new Drainage.Cell(false,false,0,true,0);
    private static final Drainage.Cell AIR=new Drainage.Cell(false,false,0,false,63);
    private record Fixture(WaterSurvey.MapView map,Drainage.Data data) {}
    private static Fixture room(Map<BlockPos,Drainage.Cell> wet,Set<BlockPos> unknown,boolean renew) {
        var all=new HashMap<>(wet);var cells=new HashMap<BlockPos,SpongeSearch.Cell>();
        for(var p:wet.keySet()) {
            cells.put(p,OPEN_WATER);
            for(var side:Direction.values()) {
                var n=p.relative(side);if(unknown.contains(n)) {cells.putIfAbsent(n,UNKNOWN);continue;}
                cells.putIfAbsent(n,DRY);all.putIfAbsent(n,side==Direction.UP?AIR:FLOOR);
            }
        }
        var blind=new HashSet<BlockPos>();for(var p:wet.keySet())for(var d:Direction.values())if(unknown.contains(p.relative(d)))blind.add(p);
        var map=new WaterSurvey.MapView(wet.keySet().iterator().next(),Set.copyOf(wet.keySet()),Map.copyOf(cells),Set.of(),Set.copyOf(blind),Set.of(),Set.of(),Set.of());
        return new Fixture(map,new Drainage.Data(all,renew));
    }
    private static DrainRoute.Spot at(BlockPos p) {return new DrainRoute.Spot(p,p.below(),true);}
    @Test void oneElevatedSourceDrainsLargePuddleWithoutCoveringEachFlowCell() {
        var wet=new HashMap<BlockPos,Drainage.Cell>();var bottom=BlockPos.ZERO;var source=bottom.above(9);
        for(int y=1;y<9;y++)wet.put(bottom.above(y),FALL);
        for(int x=-7;x<=7;x++)for(int z=-7;z<=7;z++)if(Math.abs(x)+Math.abs(z)<=7)wet.put(bottom.offset(x,0,z),FLOW);
        wet.put(source,SOURCE);
        var f=room(wet,Set.of(),true);
        var candidates=new ArrayList<DrainRoute.Spot>(); candidates.add(at(bottom)); candidates.add(at(bottom.east(4))); candidates.add(new DrainRoute.Spot(source,source.east(),true));
        var r=DrainRoute.plan(f.map,candidates,Map.of(),null,f.data);
        assertEquals(1,r.steps().size());assertEquals(source,r.steps().getFirst().spot().pos());assertEquals(1,r.steps().getFirst().sources());
        assertEquals(wet.size(),r.steps().getFirst().totalDry());assertTrue(r.steps().getFirst().settling().size()>60);
        assertEquals(0,r.unplanned());assertFalse(r.refill());assertEquals(1,r.drainage().sources()); assertEquals(wet.size()-1,r.drainage().flowing());
        assertNull(r.suggestion(),"one source should not prompt a divider");
    }
    @Test void alreadySourceFreeFlowNeedsNoSpongeUnlessAnOutsideFeederIsUnknown() {
        var wet=Map.of(BlockPos.ZERO,FLOW,BlockPos.ZERO.east(),FLOW);
        var closed=room(wet,Set.of(),true);var dry=DrainRoute.plan(closed.map,List.of(at(BlockPos.ZERO)),Map.of(),null,closed.data);
        assertTrue(dry.steps().isEmpty());assertEquals(0,dry.unplanned());assertEquals(2,dry.drainage().natural());
        var hidden=room(wet,Set.of(BlockPos.ZERO.above()),true);var pending=DrainRoute.plan(hidden.map,List.of(at(BlockPos.ZERO)),Map.of(),null,hidden.data);
        assertTrue(pending.steps().isEmpty());assertTrue(pending.partial());assertTrue(pending.unplanned()>0);assertTrue(pending.drainage().unknownFeed());
    }
    @Test void realSourcesInALongChannelArePlannedSeparatelyAndWaterDoesNotFlowUphill() {
        var wet=new HashMap<BlockPos,Drainage.Cell>();var a=BlockPos.ZERO.west(7);var b=BlockPos.ZERO.east(7);
        for(int x=-7;x<=7;x++)wet.put(BlockPos.ZERO.offset(x,0,0),x==-7||x==7?SOURCE:FLOW);
        // A high falling column cannot be supplied by a remaining floor-level source.
        wet.put(a.above(),FALL);wet.put(a.above(2),FALL);
        var f=room(wet,Set.of(),true);var r=DrainRoute.plan(f.map,List.of(at(a),at(BlockPos.ZERO),at(b)),Map.of(),null,f.data);
        assertEquals(2,r.steps().size());assertEquals(2,r.drainage().sources());assertEquals(0,r.unplanned());
        assertTrue(r.steps().stream().allMatch(s->s.sources()==1));
    }
    @Test void sourceConversionNeedsTwoAdjacentSourcesAndSupportAndCanBeDisabled() {
        var p=BlockPos.ZERO;var wet=Map.of(p,SOURCE,p.east(),SOURCE,p.south(),SOURCE);
        var f=room(wet,Set.of(),true);var terrain=new HashMap<>(f.data.cells());terrain.put(p.west(),AIR);
        var data=new Drainage.Data(terrain,true);
        var initial=WaterSettlement.initial(data,f.map.water(),Set.of());
        var after=WaterSettlement.afterSponge(initial,p.west(),List.of(p),true);
        var off=WaterSettlement.afterSponge(initial,p.west(),List.of(p),false);
        assertEquals(8,after.state().code(p));assertTrue(off.state().code(p)>0&&off.state().code(p)<8);
        var blocked=new HashMap<>(terrain);blocked.put(p.below(),AIR);
        var floating=WaterSettlement.initial(new Drainage.Data(blocked,true),f.map.water(),Set.of());
        assertNotEquals(8,WaterSettlement.afterSponge(floating,p.west(),List.of(p),true).state().code(p));
    }
    @Test void stillWetTransientFlowCanConsumeTheFirstVanillaSpongeCap() {
        var wet=new HashMap<BlockPos,Drainage.Cell>();var origin=BlockPos.ZERO;var source=origin.east(6);
        for(int y=0;y<=5;y++)for(int x=-6;x<=6;x++)for(int z=-6;z<=6;z++)
            if(Math.abs(x)+y+Math.abs(z)<=6)wet.put(origin.offset(x,y,z),y==0?FLOW:FALL);
        wet.put(source,SOURCE);var f=room(wet,Set.of(),true);
        var immediate=new SpongeSearch(origin,f.map::cell);while(immediate.result()==null)immediate.advance(128);
        assertFalse(immediate.result().absorbed().contains(source),"fixture must spend the current physical cap before reaching its source");
        var route=DrainRoute.plan(f.map,List.of(at(origin)),Map.of(),null,f.data);
        assertTrue(route.steps().isEmpty(),"cannot promise a source-reaching click by deleting flow predicted to decay first");
        assertEquals(1,route.drainage().unplannedSources());assertTrue(route.drainage().natural()>0);
    }
    @Test void knownWaterloggedSourceKeepsItsSourceIdentityAndNeedsReachableSupport() {
        var p=BlockPos.ZERO;var wet=Map.of(p,new Drainage.Cell(true,false,8,true,63,Drainage.Kind.CONTAINER,null,WATERLOGGED),p.east(),FLOW);
        var f=room(wet,Set.of(),true);var cells=new HashMap<>(f.map.cells());cells.put(p,WATERLOGGED);
        var map=new WaterSurvey.MapView(p,f.map.water(),Map.copyOf(cells),Set.of(),Set.of(),Set.of(),Set.of(),Set.of());
        var r=DrainRoute.plan(map,List.of(at(p.east())),Map.of(),null,f.data);
        assertEquals(1,r.steps().size());assertEquals(1,r.steps().getFirst().sources());assertEquals(0,r.unplanned());
    }

    @Test void unsupportedPoolPlansBothRenewalModes() {
        var wet=new LinkedHashMap<BlockPos,Drainage.Cell>();
        for(int x=0;x<20;x++)for(int z=0;z<20;z++)wet.put(new BlockPos(x,0,z),SOURCE);
        var spots=wet.keySet().stream().map(p->new DrainRoute.Spot(p,p,false)).toList();
        for(boolean renewal:List.of(true,false)) {
            var f=room(wet,Set.of(),renewal);
            var route=DrainRoute.plan(f.map,spots,Map.of(),null,f.data);
            assertTrue(route.steps().size()>1);
            assertTrue(route.steps().stream().allMatch(s->s.spot().midair()));
            assertEquals(0,route.unplanned());
            assertFalse(route.partitionRequired());
            assertNull(route.suggestion());
            var state=WaterSettlement.initial(f.data,f.map.water(),Set.of());
            while(!route.steps().isEmpty()){
                var step=route.steps().getFirst();
                state=WaterSettlement.afterSponge(state,step.spot().pos(),step.drain().absorbed(),renewal).state();
                route=DrainRoute.advance(route,Map.of());
                assertEquals(state.pocketWater(),route.pocket());
                assertEquals(state.water(),route.waterCodes());
            }
            assertTrue(state.pocketWater().isEmpty());
            if(renewal) {
                var interior=spots.stream().filter(s->s.pos().getX()>=7 && s.pos().getX()<13
                        && s.pos().getZ()>=7 && s.pos().getZ()<13).toList();
                var stalled=DrainRoute.plan(f.map,interior,Map.of(),null,f.data);
                assertTrue(stalled.partitionRequired());
                assertTrue(stalled.steps().isEmpty());
                assertEquals(wet.size(),stalled.unplanned());
                assertNotNull(stalled.suggestion());
            }
        }
    }

    @Test void maximumSurveyPublishesPlayablePrefixBeforeCompleting() {
        var wet=new LinkedHashMap<BlockPos,Drainage.Cell>();
        for(int x=0;x<32;x++)for(int z=0;z<32;z++)for(int y=0;y<8;y++)
            wet.put(new BlockPos(x,y,z),SOURCE);
        var f=room(wet,Set.of(),false);
        var spots=wet.keySet().stream().map(p->new DrainRoute.Spot(p,p,false)).toList();
        var seen=new ArrayList<DrainRoute.Result>();
        assertThrows(java.util.concurrent.CancellationException.class,()->
            DrainRoute.plan(f.map,spots,Map.of(),null,f.data,new net.minecraft.world.phys.Vec3(16,10,16),true,r->{
                seen.add(r);
                throw new java.util.concurrent.CancellationException();
            }));
        var preview=seen.getFirst();
        assertTrue(preview.partial());
        assertEquals(8192,preview.pocket().size());
        assertEquals(3,preview.steps().size());
        assertEquals(2,DrainRoute.advance(preview,Map.of()).steps().size());
    }

    @Test void deepSourcePool() {
        checkGrid(12,10);
        checkGrid(16,12);
    }
    private void checkGrid(int width,int depth){
        var wet=new LinkedHashMap<BlockPos,Drainage.Cell>();
        for(int x=0;x<width;x++)for(int z=0;z<width;z++)for(int y=0;y<depth;y++)
            wet.put(new BlockPos(x,y,z),SOURCE);
        var f=room(wet,Set.of(),true);
        var spots=wet.keySet().stream().map(p->new DrainRoute.Spot(p,p,false)).toList();
        var r=DrainRoute.plan(f.map,spots,Map.of(),null,f.data,new net.minecraft.world.phys.Vec3(6,12,6),true);
        assertTrue(r.steps().isEmpty());
        assertTrue(r.partitionRequired());
        assertNotNull(r.suggestion());
        assertEquals(wet.size(),r.unplanned());
        System.out.printf("GRID %d wall=%d sponges=%d%n",width,r.suggestion().blocks().size(),r.suggestion().route().size());
        assertTrue(r.suggestion().automatic());
        var grid=r.suggestion();
        assertTrue(grid.blocks().size()<=2*width*depth,"more than two full walls");
        assertTrue(grid.route().size()<=(width==12?40:75),"excessive sponge use");
        for(var p:grid.blocks()){
            assertTrue(wet.containsKey(p));
            if(p.getY()>0)assertTrue(grid.blocks().contains(p.below()));
        }
        var built=DrainRoute.afterConstruction(r,Map.of());
        assertEquals(wet.size()-grid.blocks().size(),built.pocket().size());
        assertEquals(grid.route(),built.steps());
        while(!built.steps().isEmpty()){
            var step=built.steps().getFirst();
            assertTrue(built.pocket().contains(step.spot().pos()));
            assertTrue(Collections.disjoint(step.drain().absorbed(),grid.blocks()));
            built=DrainRoute.advance(built,Map.of());
        }
        assertTrue(built.pocket().isEmpty());
        if(width==12)assertNull(DrainRoute.plan(f.map,spots,Map.of(),null,f.data,net.minecraft.world.phys.Vec3.ZERO,false).suggestion());
        assertEquals(2,HudFeedback.areaRows(r,false,false).size());
        assertTrue(RouteDisplay.marked(r,true).isEmpty());
        assertTrue(r.faces().isEmpty());
    }

    @Test void narrowShaftStaysDryBetweenSponges() {
        var wet=new LinkedHashMap<BlockPos,Drainage.Cell>();
        for(int x=0;x<3;x++)for(int z=0;z<3;z++)for(int y=0;y<14;y++)
            wet.put(new BlockPos(x,y,z),SOURCE);
        var f=room(wet,Set.of(),true);
        var spots=wet.keySet().stream().map(p->new DrainRoute.Spot(p,p,false)).toList();
        var r=DrainRoute.plan(f.map,spots,Map.of(),null,f.data);
        var state=WaterSettlement.initial(f.data,f.map.water(),Set.of());
        assertEquals(2,DrainRoute.plan(f.map,spots.reversed(),Map.of(),null,f.data).steps().size());
        for(var step:r.steps()){
            var pos=step.spot().pos();
            var drain=new SpongeSearch(pos,state::cell);
            while(drain.result()==null)drain.advance(128);
            assertEquals(step.drain().absorbed(),drain.result().absorbed());
            var settled=WaterSettlement.afterSponge(state,pos,drain.result().absorbed(),true);
            assertFalse(settled.limited());
            assertTrue(state.pocketWater().size()-settled.state().pocketWater().size()>1);
            state=settled.state();
        }
        assertTrue(state.pocketWater().isEmpty());
        assertEquals(2,r.steps().size());
    }
}
