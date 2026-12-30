package com.agentkosticka.spongeplanner;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import java.util.List;

/** Values verified by a visibility ray. Never resolve a hidden cell's new state from here. */
record WaterObservation(BlockState state,SpongeSearch.Cell cell,float height,boolean passage,
                        boolean replaceable,boolean fullBlock,List<AABB> outline) {
    static WaterObservation seen(ClientLevel level,BlockPos p,BlockState state) {
        var cell=VisibleWater.classify(state);
        var fluid=state.getFluidState();
        boolean dry=fluid.isEmpty();
        boolean passage=dry && (state.isAir() || state.is(Blocks.SPONGE) || state.is(Blocks.WET_SPONGE)
                || state.getCollisionShape(level,p).isEmpty());
        return new WaterObservation(state,cell,fluid.getOwnHeight(),passage,state.canBeReplaced(),
                state.isCollisionShapeFullBlock(level,p),List.copyOf(state.getShape(level,p,CollisionContext.empty()).toAabbs()));
    }

    boolean sameMaterial(WaterObservation other) {
        return other!=null && state.getBlock()==other.state.getBlock() && cell==other.cell
                && state.getFluidState().equals(other.state.getFluidState()) && height==other.height
                && passage==other.passage && replaceable==other.replaceable && fullBlock==other.fullBlock
                && outline.equals(other.outline);
    }
}
