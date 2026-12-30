package com.agentkosticka.spongeplanner;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.BiConsumer;

final class VisibleWater implements Function<BlockPos, SpongeSearch.Cell> {
    private final ClientLevel level;
    private final LocalPlayer player;
    private final Vec3 eye;
    private final Map<BlockPos, SpongeSearch.Cell> cache = new HashMap<>();

    private final Map<BlockPos,Float> heights;
    private final BiConsumer<BlockPos,BlockState> observer;
    VisibleWater(ClientLevel level, LocalPlayer player, Vec3 eye) { this(level,player,eye,false); }
    VisibleWater(ClientLevel level, LocalPlayer player, Vec3 eye, boolean collectHeights) {
        this(level,player,eye,collectHeights,null);
    }
    VisibleWater(ClientLevel level,LocalPlayer player,Vec3 eye,boolean collectHeights,BiConsumer<BlockPos,BlockState> observer) {
        this.heights = collectHeights ? new HashMap<>() : null;
        this.observer=observer;
        this.level = level;
        this.player = player;
        this.eye = eye;
    }

    @Override public SpongeSearch.Cell apply(BlockPos pos) {
        return cache.computeIfAbsent(pos, p -> {
            if (level.isOutsideBuildHeight(p)) return SpongeSearch.Cell.DRY;
            if (!level.hasChunkAt(p) || !canSee(level, player, eye, p)) return SpongeSearch.Cell.UNKNOWN;
            var state = level.getBlockState(p);
            if(observer!=null) observer.accept(p,state);
            var cell = classify(state);
            if (heights != null && cell.absorbable()) heights.put(p,state.getFluidState().getOwnHeight());
            return cell;
        });
    }

    // A verified, direct ray to a support face also exposes that known block.
    void observeSupport(BlockPos p) { if(observer!=null) observer.accept(p,level.getBlockState(p)); }

    Map<BlockPos,Float> heights() { return heights; }

    boolean dryPassage(BlockPos p) {
        // Called only for a currently visible dry cell that used to be water in this area.
        var state=level.getBlockState(p);
        if (!state.getFluidState().isEmpty()) return false;
        return state.isAir() || state.is(Blocks.SPONGE) || state.is(Blocks.WET_SPONGE)
                || state.getCollisionShape(level,p).isEmpty();
    }

    static boolean canSee(ClientLevel level, LocalPlayer player, Vec3 eye, BlockPos p) {
        Vec3 end = Vec3.atCenterOf(p);
        if (!loaded(level, eye, end)) return false;
        var hit = level.clip(new ClipContext(eye, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(p);
    }

    static boolean loaded(ClientLevel level, Vec3 start, Vec3 end) {
        int x0 = (int)Math.floor(Math.min(start.x, end.x)) >> 4;
        int x1 = (int)Math.floor(Math.max(start.x, end.x)) >> 4;
        int z0 = (int)Math.floor(Math.min(start.z, end.z)) >> 4;
        int z1 = (int)Math.floor(Math.max(start.z, end.z)) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (!level.hasChunkAt(x << 4, z << 4)) return false;
        return true;
    }

    static SpongeSearch.Cell classify(BlockState state) {
        var fluid = state.getFluidState();
        if (!fluid.is(FluidTags.WATER)) return SpongeSearch.Cell.DRY;
        if (!net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft"))
            return SpongeSearch.Cell.UNKNOWN;
        if (state.getBlock() instanceof LiquidBlock || state.is(Blocks.BUBBLE_COLUMN))
            return fluid.isSource() || fluid.getAmount() > 1 ? SpongeSearch.Cell.OPEN_WATER : SpongeSearch.Cell.THIN_FLOW;
        if (state.is(Blocks.KELP) || state.is(Blocks.KELP_PLANT) || state.is(Blocks.SEAGRASS) || state.is(Blocks.TALL_SEAGRASS))
            return SpongeSearch.Cell.PLANT;
        if (state.getBlock() instanceof SimpleWaterloggedBlock
                && state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED))
            return SpongeSearch.Cell.WATERLOGGED;
        // Never call a block's pickup handler just to find out what it would do.
        if (state.getBlock() instanceof BucketPickup) return SpongeSearch.Cell.UNKNOWN;
        return SpongeSearch.Cell.DRY;
    }
}
