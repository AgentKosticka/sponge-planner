package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.agentkosticka.spongeplanner.SpongeSearch.Cell.*;
import static org.junit.jupiter.api.Assertions.*;

final class WaterAreaTest {
    static final BlockPos O = BlockPos.ZERO;
    static WaterSurvey.MapView survey(BlockPos seed,int range,int cap,List<BlockPos> starts,Function<BlockPos,SpongeSearch.Cell> view) {
        var s = new WaterSurvey(seed,range,cap,starts,view);
        for (int i=0;i<20000 && s.result()==null;i++) s.advance(1);
        assertNotNull(s.result());
        return s.result();
    }
    static WaterSurvey.MapView room(Set<BlockPos> wet) {
        return survey(O,16,WaterSurvey.CAP,List.of(O),p -> wet.contains(p)?OPEN_WATER:DRY);
    }
    static DrainRoute.Result route(WaterSurvey.MapView map) {
        return DrainRoute.plan(map,map.water().stream().map(p->new DrainRoute.Spot(p,p.below(),true)).toList(),Map.of(),null);
    }

    @Test void sealedConnectedPocketExcludesCornerAndSecondRoom() {
        var inside = Set.of(O,O.east(),O.east(2),O.east(2).above());
        var wet = new HashSet<>(inside); wet.add(O.south().west()); wet.add(O.east(4));
        var m=room(wet); assertEquals(inside,m.water()); assertTrue(m.open().isEmpty()); assertTrue(m.blind().isEmpty());
        var r=route(m); assertEquals(1,r.steps().size()); assertEquals(4,r.steps().getFirst().removed());
        assertEquals(0,r.unplanned()); assertNull(r.suggestion()); assertFalse(r.refill());
    }

    @Test void unknownAndKnownContinuationAreDifferent() {
        var m=survey(O,4,50,List.of(O),p->{
            if (p.equals(O.north())) return UNKNOWN;
            if (p.equals(O.north(2))) fail("survey crossed occlusion");
            return p.getY()==0 && p.getZ()==0 && p.getX()>=0 ? OPEN_WATER : DRY;
        });
        assertEquals(5,m.water().size()); assertTrue(m.open().contains(O.east(4))); assertEquals(Set.of(O),m.blind());
        assertTrue(route(m).partial()); assertTrue(route(m).open());
    }

    @Test void denseOpenAreaHasBoundedWorkNoClaimOfOceanVolume() {
        var n=new AtomicInteger(); var scan=new WaterSurvey(O,16,80,List.of(O),p->{n.incrementAndGet();return OPEN_WATER;});
        while(scan.result()==null) {
            int before=n.get(); assertTrue(scan.advance(5)<=5); assertTrue(n.get()-before<=5);
        }
        var m=scan.result(); assertEquals(80,m.water().size()); assertFalse(m.open().isEmpty());
        var r=route(m); assertTrue(r.open()); assertNull(r.suggestion(),"no straight wall isolates the open source side");
    }

    @Test void whenOriginDriesFindsPreviouslySeenWaterNotAnUnseenRoom() {
        var s=survey(O,8,50,List.of(O,O.east(2),O.east(3)),p->p.equals(O.east(2))||p.equals(O.east(3))||p.equals(O.west(2))?OPEN_WATER:DRY);
        assertEquals(O.east(2),s.seed()); assertEquals(Set.of(O.east(2),O.east(3)),s.water());
    }

    @Test void alternatePlacementsReduceRemainingWaterAndNeverReuseADryCellAsNewWater() {
        var wet=new HashSet<BlockPos>(); for(int x=-14;x<=14;x++) for(int z=0;z<3;z++) wet.add(O.offset(x,0,z));
        var r=route(room(wet)); assertTrue(r.steps().size()>=2); assertTrue(r.refill()); assertEquals(0,r.unplanned());
        var seen=new HashSet<BlockPos>();
        for(var step:r.steps()) {
            var cells=new HashSet<>(step.drain().absorbed()); if (!seen.contains(step.spot().pos())) cells.add(step.spot().pos());
            assertEquals(step.removed(),cells.size()); assertTrue(Collections.disjoint(seen,cells)); seen.addAll(cells);
        }
        assertEquals(wet,seen);
    }

    @Test void inletDividerIsOptionalAndOnlyModelsTheSelectedSide() {
        var wet=new HashSet<BlockPos>();
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)wet.add(O.offset(x,0,z));
        for(int x=5;x<=15;x++)for(int z=-3;z<=3;z++)wet.add(O.offset(x,0,z));
        var throat=O.east(4); wet.add(throat);
        var map=room(wet); var live=route(map); assertNotNull(live.suggestion());
        assertEquals(Set.of(throat),live.suggestion().blocks()); assertEquals(wet,live.pocket());
        var model=DrainRoute.plan(map,map.water().stream().map(p->new DrainRoute.Spot(p,p.below(),true)).toList(),Map.of(),live.suggestion());
        assertEquals(49,model.pocket().size()); assertFalse(model.pocket().contains(throat)); assertNotNull(model.modeled());
        assertTrue(model.steps().stream().noneMatch(s->s.drain().absorbed().stream().anyMatch(p->p.getX()>3)));
        assertEquals(wet,map.water(),"a virtual wall must not modify the live survey");
        wet.remove(throat); var built=room(wet); assertNull(DrainRoute.plan(built,List.of(),Map.of(),live.suggestion()).modeled());
    }

    @Test void noPlacementOnWaterloggedSlabWithoutAccessibleSupport() {
        var m=survey(O,8,48,List.of(O),p->p.equals(O)?WATERLOGGED:DRY);
        var r=DrainRoute.plan(m,List.of(),Map.of(),null);
        assertEquals(1,r.unplanned()); assertTrue(r.steps().isEmpty());
        var fromSide=DrainRoute.plan(m,List.of(new DrainRoute.Spot(O.east(),O.east().below(),true)),Map.of(),null);
        assertEquals(1,fromSide.steps().getFirst().removed()); assertEquals(0,fromSide.unplanned());
    }

    @Test void outlineMergesRunsAndLeavesTheInteriorEmpty() {
        var wet=new HashSet<BlockPos>(); for(int x=0;x<5;x++)for(int z=0;z<4;z++)wet.add(O.offset(x,0,z));
        var r=route(room(wet)); assertEquals(4,r.lines().size());
        assertEquals(18,r.lines().stream().mapToInt(l->l.to()-l.from()).sum());
    }

    @Test void contiguousWaterHasASingleSkinNotTwoStacksOfFaces() {
        var water=Set.of(O,O.east());
        var drain=new SpongeSearch.Plan(O.west(),List.copyOf(water),Set.of(),0,false);
        var faces=DrainShape.mesh(drain,water,Map.of(O,.5f,O.east(),.5f));
        assertEquals(6,faces.size()); assertTrue(faces.stream().allMatch(f->f.hi().y<.52));
        assertEquals(1,faces.stream().filter(f->f.side()==net.minecraft.core.Direction.UP).count());
    }

    @Test void boundedSampleKeepsRoomCenterAndDoesNotChangeWhenCrossingWorldZero() {
        var wet=new HashSet<BlockPos>(); var spots=new ArrayList<DrainRoute.Spot>();
        for(int x=-5;x<=5;x++)for(int z=-5;z<=5;z++) { var p=O.offset(x,0,z); wet.add(p); spots.add(new DrainRoute.Spot(p,p.below(),x<0)); }
        Collections.shuffle(spots,new Random(17));
        var eye=new net.minecraft.world.phys.Vec3(-7,3,-2);
        var original=DrainRoute.sample(spots,eye,O,wet).stream().map(DrainRoute.Spot::pos).toList();
        assertTrue(original.contains(O)); assertTrue(original.size()<=DrainRoute.MAX_SPOTS);
        var offset=new BlockPos(-43,7,30);
        var shifted=spots.stream().map(s->new DrainRoute.Spot(s.pos().offset(offset),s.support().offset(offset),s.inReach())).toList();
        var water2=new HashSet<BlockPos>(); wet.forEach(p->water2.add(p.offset(offset)));
        assertEquals(original,DrainRoute.sample(shifted,eye.add(offset.getX(),offset.getY(),offset.getZ()),offset,water2)
                .stream().map(s->s.pos().subtract(offset)).toList());
    }

    @Test void finishOneSealedRoomBeforeChoosingAnEasierPartialDrain() {
        var wet=new HashSet<BlockPos>();
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)wet.add(O.offset(x,0,z));
        var choices=List.of(new DrainRoute.Spot(O.east(),O.east().below(),true),new DrainRoute.Spot(O,O.below(),false));
        var r=DrainRoute.plan(room(wet),choices,Map.of(),null);
        assertEquals(1,r.steps().size()); assertEquals(49,r.steps().getFirst().removed());
    }
}
