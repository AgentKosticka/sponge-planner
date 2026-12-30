package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

final class DrainProgressTest {
    @Test void largeConnectedPoolKeepsEveryPredictedStepInOrder() {
        var water=new HashSet<BlockPos>();
        var cells=new HashMap<BlockPos,SpongeSearch.Cell>();
        var physics=new HashMap<BlockPos,Drainage.Cell>();
        var source=new Drainage.Cell(true,false,8,false,63);
        var floor=new Drainage.Cell(false,false,0,true,0);
        var air=new Drainage.Cell(false,false,0,false,63);
        var spots=new ArrayList<DrainRoute.Spot>();
        for(int x=-16;x<=16;x++)for(int z=-16;z<=16;z++) {
            var p=BlockPos.ZERO.offset(x,0,z);water.add(p);cells.put(p,SpongeSearch.Cell.OPEN_WATER);physics.put(p,source);
            spots.add(new DrainRoute.Spot(p,p.below(),false));
            for(var side:Direction.values()){
                var q=p.relative(side);cells.putIfAbsent(q,SpongeSearch.Cell.DRY);
                physics.putIfAbsent(q,side==Direction.UP?air:floor);
            }
        }
        var map=new WaterSurvey.MapView(BlockPos.ZERO,Set.copyOf(water),Map.copyOf(cells),Set.of(),Set.of(),Set.of(),Set.of(),Set.of());
        var sampled=DrainRoute.sample(spots,new Vec3(0,12,0),BlockPos.ZERO,water,water);
        assertTrue(sampled.size()>56);assertTrue(sampled.size()<=DrainRoute.MAX_SPOTS);
        var ordered=new LinkedHashSet<>(sampled);ordered.addAll(spots);
        var plan=DrainRoute.plan(map,List.copyOf(ordered),Map.of(),null,new Drainage.Data(physics,false));
        assertEquals(1089,plan.pocket().size());assertEquals(1089,plan.drainage().sources());
        assertTrue(plan.steps().size()>15,"only "+plan.steps().size()+" placements, "+plan.unplanned()+" unplanned, sources="+plan.drainage().unplannedSources());
        assertEquals(0,plan.unplanned(),"large pool omitted "+plan.unplanned()+" water");
        var original=plan.steps();
        for(int i=1;i<=original.size();i++) {
            var prior=plan;
            plan=DrainRoute.advance(plan,Map.of());
            assertSame(map,plan.survey());
            assertEquals(original.subList(i,original.size()),plan.steps());
            assertTrue(prior.pocket().containsAll(plan.pocket()));
            assertTrue(original.get(i-1).expectedWater().containsKey(original.get(i-1).spot().pos()));
        }
        assertTrue(plan.pocket().isEmpty());assertEquals(0,plan.drainage().sources());
    }
}
