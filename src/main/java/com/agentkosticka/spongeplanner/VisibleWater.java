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
import java.util.Set;
import java.util.HashSet;
import java.util.function.Function;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class VisibleWater implements Function<BlockPos, SpongeSearch.Cell> {
    private final ClientLevel level;
    private final LocalPlayer player;
    private final Vec3 eye;
    private final Map<BlockPos, SpongeSearch.Cell> cache = new HashMap<>();

    private final Map<BlockPos,Float> heights;
    private final BiConsumer<BlockPos,WaterObservation> observer;
    private final Map<BlockPos,WaterObservation> memory;
    private final Consumer<BlockPos> frontier;
    private final Map<BlockPos,WaterObservation> seen=new HashMap<>();
    private final Set<BlockPos> remembered=new HashSet<>();
    VisibleWater(ClientLevel level, LocalPlayer player, Vec3 eye) { this(level,player,eye,false); }
    VisibleWater(ClientLevel level, LocalPlayer player, Vec3 eye, boolean collectHeights) {
        this(level,player,eye,collectHeights,Map.of(),null,null);
    }
    VisibleWater(ClientLevel level,LocalPlayer player,Vec3 eye,boolean collectHeights,Map<BlockPos,WaterObservation> memory,
                 BiConsumer<BlockPos,WaterObservation> observer,Consumer<BlockPos> frontier) {
        this.heights = collectHeights ? new HashMap<>() : null;
        this.observer=observer; this.memory=memory; this.frontier=frontier;
        this.level = level;
        this.player = player;
        this.eye = eye;
    }

    @Override public SpongeSearch.Cell apply(BlockPos pos) {
        return cache.computeIfAbsent(pos, p -> {
            if (level.isOutsideBuildHeight(p)) return SpongeSearch.Cell.DRY;
            if(observer==null) {
                if (!chunkLoaded(level,p) || !canSee(level,player,eye,p)) return SpongeSearch.Cell.UNKNOWN;
                var state=level.getBlockState(p); var cell=classify(state);
                if(heights!=null && cell.absorbable()) heights.put(p,state.getFluidState().getOwnHeight());
                return cell;
            }
            WaterObservation o;
            if(chunkLoaded(level,p) && canSee(level,player,eye,p)) o=record(p);
            else {
                o=memory.get(p);
                if(o==null) { frontier.accept(p); return SpongeSearch.Cell.UNKNOWN; }
                remembered.add(p); seen.putIfAbsent(p,o);
            }
            if(o.cell().absorbable()) heights.put(p,o.height());
            return o.cell();
        });
    }

    private WaterObservation record(BlockPos p) {
        // A later support ray may not overwrite the state used for the first water sample.
        var existing=seen.get(p); if(existing!=null)return existing;
        var o=WaterObservation.seen(level,p,level.getBlockState(p)); seen.put(p,o); observer.accept(p,o); return o;
    }

    // Called only after a real support-face ray has exposed that block.
    WaterObservation observeSupport(BlockPos p) { return record(p); }
    WaterObservation observation(BlockPos p) { apply(p); return seen.get(p); }
    WaterObservation sampled(BlockPos p) { return seen.get(p); }
    Map<BlockPos,WaterObservation> observedSnapshot() { return Map.copyOf(seen); }
    boolean wasRemembered(BlockPos p) { return remembered.contains(p); }
    Set<BlockPos> remembered() { return remembered; }
    Drainage.Data drainage(boolean renewal) {
        var cells=new HashMap<BlockPos,Drainage.Cell>(); seen.forEach((p,o)->cells.put(p,o.drainage()));
        return new Drainage.Data(cells,renewal);
    }
    Map<BlockPos,Float> heights() { return heights; }

    boolean dryPassage(BlockPos p) {
        if(observer!=null) { var o=observation(p); return o!=null && o.passage(); }
        var state=level.getBlockState(p);
        if (!state.getFluidState().isEmpty()) return false;
        return state.isAir() || state.is(Blocks.SPONGE) || state.is(Blocks.WET_SPONGE)
                || state.getCollisionShape(level,p).isEmpty();
    }

    static boolean canSee(ClientLevel level,LocalPlayer player,Vec3 eye,BlockPos p) {
        Vec3 center=Vec3.atCenterOf(p);
        if(clear(level,player,eye,p,center))return true;
        // A visible floor's top face can be reachable even when a grazing
        // centre ray enters the next floor block first. Sample only faces
        // actually exposed to this eye, exactly as the Fluid Preview survey.
        if(eye.y>p.getY()+1&&clear(level,player,eye,p,center.add(0,.499,0)))return true;
        if(eye.y<p.getY()&&clear(level,player,eye,p,center.add(0,-.499,0)))return true;
        double x=eye.x-center.x,z=eye.z-center.z;
        if(Math.abs(x)>=Math.abs(z))return Math.abs(x)>.5&&clear(level,player,eye,p,center.add(Math.copySign(.499,x),0,0));
        return Math.abs(z)>.5&&clear(level,player,eye,p,center.add(0,0,Math.copySign(.499,z)));
    }
    private static boolean clear(ClientLevel level,LocalPlayer player,Vec3 eye,BlockPos p,Vec3 end){
        if(!loaded(level,eye,end))return false;
        var hit=level.clip(new ClipContext(eye,end,ClipContext.Block.VISUAL,ClipContext.Fluid.NONE,player));
        return hit.getType()==HitResult.Type.MISS||hit.getBlockPos().equals(p);
    }

    // ClientLevel.hasChunk returns true even for the placeholder empty chunk in 26.4.1.
    // Query the actual cache with a non-loading lookup instead.
    static boolean chunkLoaded(ClientLevel level,BlockPos p) {
        return level.getChunkSource().hasChunk(p.getX()>>4,p.getZ()>>4);
    }

    static boolean loaded(ClientLevel level, Vec3 start, Vec3 end) {
        int x0 = (int)Math.floor(Math.min(start.x, end.x)) >> 4;
        int x1 = (int)Math.floor(Math.max(start.x, end.x)) >> 4;
        int z0 = (int)Math.floor(Math.min(start.z, end.z)) >> 4;
        int z1 = (int)Math.floor(Math.max(start.z, end.z)) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (!level.getChunkSource().hasChunk(x,z)) return false;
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
