package com.agentkosticka.spongeplanner;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import java.util.List;

/** Values verified by a visibility ray. Never resolve a hidden cell's new state from here. */
record WaterObservation(BlockState state,SpongeSearch.Cell cell,float height,boolean passage,
                        boolean replaceable,boolean fullBlock,int fluidFaces,List<AABB> outline) {
    static WaterObservation seen(ClientLevel level,BlockPos p,BlockState state) {
        var cell=VisibleWater.classify(state);
        var fluid=state.getFluidState();
        boolean dry=fluid.isEmpty();
        var collision=state.getCollisionShape(level,p); int faces=collision.isEmpty()?63:0;
        if(!collision.isEmpty()&&collision!=Shapes.block()) for(var side:Direction.values())
            if(!Shapes.mergedFaceOccludes(collision,Shapes.empty(),side)) faces|=1<<side.ordinal();
        boolean passage=dry && (state.isAir() || state.is(Blocks.SPONGE) || state.is(Blocks.WET_SPONGE)
                || collision.isEmpty());
        return new WaterObservation(state,cell,fluid.getOwnHeight(),passage,state.canBeReplaced(),
                state.isCollisionShapeFullBlock(level,p),faces,List.copyOf(state.getShape(level,p,CollisionContext.empty()).toAabbs()));
    }

    Drainage.Cell drainage() {
        var f=state.getFluidState(); boolean water=f.is(net.minecraft.tags.FluidTags.WATER);
        return new Drainage.Cell(water&&f.isSource(),water&&f.isFalling(),water?f.getAmount():0,state.isSolid(),fluidFaces);
    }

    /** Water level, plant removal, and waterlogging are distinct from building. */
    boolean fluidChange(WaterObservation old) {
        if(old==null)return false;
        if(state.is(Blocks.WATER) && old.state.is(Blocks.WATER))return true;
        if(state.getBlock()==old.state.getBlock())
            return (cell.absorbable()||old.cell.absorbable()) && fullBlock==old.fullBlock
                    && fluidFaces==old.fluidFaces && outline.equals(old.outline);
        return (cell.absorbable()||state.isAir()) && (old.cell.absorbable()||old.state.isAir())
                && cell!=SpongeSearch.Cell.WATERLOGGED && old.cell!=SpongeSearch.Cell.WATERLOGGED;
    }

    boolean sameMaterial(WaterObservation other) {
        return other!=null && state.getBlock()==other.state.getBlock() && cell==other.cell
                && state.isSolid()==other.state.isSolid() && state.getFluidState().equals(other.state.getFluidState()) && height==other.height
                && passage==other.passage && replaceable==other.replaceable && fullBlock==other.fullBlock && fluidFaces==other.fluidFaces
                && outline.equals(other.outline);
    }
}
