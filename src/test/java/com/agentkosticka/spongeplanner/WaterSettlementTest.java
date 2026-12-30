package com.agentkosticka.spongeplanner;

import java.util.*;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaterSettlementTest {
    private static final Drainage.Cell AIR=new Drainage.Cell(false,false,0,false,63);
    private static final Drainage.Cell WALL=new Drainage.Cell(false,false,0,true,0);
    private static final Drainage.Cell SOURCE=new Drainage.Cell(true,false,8,false,63);
    private static final Drainage.Cell FLOW=new Drainage.Cell(false,false,5,false,63);
    private static final Drainage.Cell FALL=new Drainage.Cell(false,true,8,false,63);
    private static final BlockPos O=BlockPos.ZERO;
    private static Map<BlockPos,Drainage.Cell> room(int radius,int height){
        var cells=new HashMap<BlockPos,Drainage.Cell>();
        for(int x=-radius-1;x<=radius+1;x++)for(int z=-radius-1;z<=radius+1;z++)for(int y=-1;y<=height+1;y++)
            cells.put(new BlockPos(x,y,z),y==-1||y==height+1||Math.abs(x)==radius+1||Math.abs(z)==radius+1?WALL:AIR);
        return cells;
    }
    private static WaterSettlement.State initial(Map<BlockPos,Drainage.Cell> cells){
        var wet=new HashSet<BlockPos>();for(var e:cells.entrySet())if(e.getValue().amount()>0)wet.add(e.getKey());
        return WaterSettlement.initial(new Drainage.Data(cells,true),wet,Set.of());
    }
    @Test void densePoolRenewsRemovedSourcesButSpongeRemainsSolid(){
        var cells=room(4,1);var absorbed=new ArrayList<BlockPos>();
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var p=new BlockPos(x,0,z);cells.put(p,SOURCE);if(Math.abs(x)<=1&&Math.abs(z)<=1&&!p.equals(O))absorbed.add(p);
        }
        var state=initial(cells);var on=WaterSettlement.afterSponge(state,O,absorbed,true);
        assertEquals(80,on.state().pocketWater().size());assertEquals(0,on.state().code(O));assertTrue(on.state().supportExists(O));
        for(var p:absorbed){assertEquals(8,on.state().code(p));assertTrue(on.touched().contains(p));}
        var off=WaterSettlement.afterSponge(state,O,absorbed,false);
        assertEquals(80,off.state().pocketWater().size());for(var p:absorbed)assertTrue(off.state().code(p)>0&&off.state().code(p)<8);
        assertEquals(81,state.pocketWater().size());assertFalse(on.partial());assertFalse(off.partial());
    }
    @Test void unsupportedWaterfallDrainsAfterSpongeCutsItsSource(){
        var cells=room(4,8);for(int y=0;y<8;y++)cells.put(O.above(y),FALL);cells.put(O.above(8),SOURCE);
        var r=WaterSettlement.afterSponge(initial(cells),O.above(8),List.of(O.above(7)),true);
        assertTrue(r.state().pocketWater().isEmpty());assertTrue(r.ticks()>0);assertTrue(r.touched().contains(O));assertFalse(r.partial());
    }
    @Test void sourceWaterloggedBlockRetainsSupportWhenDrainedAndCanRenew(){
        var cells=room(3,1);var wet=new Drainage.Cell(true,false,8,false,63,Drainage.Kind.CONTAINER,net.minecraft.world.phys.shapes.Shapes.box(0,0,0,1,.5,1),SpongeSearch.Cell.WATERLOGGED);
        cells.put(O,wet);cells.put(O.east(),SOURCE);cells.put(O.west(),SOURCE);
        var state=initial(cells);BlockPos sponge=O.north();
        var off=WaterSettlement.afterSponge(state,sponge,List.of(O),false);
        assertEquals(0,off.state().code(O));assertTrue(off.state().supportExists(O));
        var on=WaterSettlement.afterSponge(state,sponge,List.of(O),true);
        assertEquals(8,on.state().code(O));assertEquals(SpongeSearch.Cell.WATERLOGGED,on.state().cell(O));assertTrue(on.touched().contains(O));
    }
    @Test void unknownFeederNeverClaimsDryOrInventsSource(){
        var cells=room(3,2);cells.put(O,FLOW);cells.remove(O.above());
        var r=WaterSettlement.settle(initial(cells),true);
        assertTrue(r.partial());assertTrue(r.state().code(O)>0);assertEquals(0,r.state().code(O.above()));
        assertEquals(SpongeSearch.Cell.UNKNOWN,r.state().cell(O.above()));
    }
    @Test void externalObservedSourceStaysFixedAndCanRefillPocket(){
        var cells=room(3,1);cells.put(O,SOURCE);cells.put(O.east(),SOURCE);
        var state=WaterSettlement.initial(new Drainage.Data(cells,false),Set.of(O),Set.of());
        var result=WaterSettlement.afterSponge(state,O.west(),List.of(O),false);
        assertEquals(8,result.state().code(O.east()));assertFalse(result.state().pocketWater().contains(O.east()));
        assertEquals(7,result.state().code(O));assertTrue(result.touched().contains(O));
    }
}
