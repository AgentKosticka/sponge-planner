package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.*;

/** Immutable water and terrain observations for the native-style tick model. */
final class Drainage {
    enum Kind { AIR,WASHABLE,CONTAINER,WALL,BLUE_ICE,UNKNOWN }
    record Cell(boolean source,boolean falling,int amount,boolean solid,int faces,Kind kind,
                net.minecraft.world.phys.shapes.VoxelShape collision,SpongeSearch.Cell absorbableKind) {
        Cell(boolean source,boolean falling,int amount,boolean solid,int faces){
            this(source,falling,amount,solid,faces,solid?Kind.WALL:Kind.AIR,null,
                amount==0?SpongeSearch.Cell.DRY:amount==1&&!source&&!falling?SpongeSearch.Cell.THIN_FLOW:SpongeSearch.Cell.OPEN_WATER);
        }
        int code(){return amount==0?0:source?8:falling?9:amount;}
        boolean known(){return kind!=Kind.UNKNOWN;}
        boolean open(Direction d){return (faces&(1<<d.ordinal()))!=0;}
    }
    record Data(Map<BlockPos,Cell> cells,boolean renewal){
        Data {cells=Map.copyOf(cells);}
        Data withRenewal(boolean value){return new Data(cells,value);}
        Set<BlockPos> sources(){
            var out=new HashSet<BlockPos>();for(var e:cells.entrySet())if(e.getValue().source())out.add(e.getKey());return Set.copyOf(out);
        }
    }
    record Summary(int sources,int flowing,int natural,int unplannedSources,boolean unknownFeed,boolean renewalRisk){}
}
