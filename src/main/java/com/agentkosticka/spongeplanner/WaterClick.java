package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

public final class WaterClick {
    public static HitResult target(Minecraft mc, HitResult original) {
        var route=AreaPlanner.result();
        if(route==null || route.modeled()!=null || route.steps().isEmpty() || AreaPlanner.hasDivider()
                || !SpongePlanner.SETTINGS.midairClick || !SpongePlanner.SETTINGS.midairPlanning
                || original==null || original.getType()==HitResult.Type.ENTITY || !SpongePlanner.active(mc)) return original;
        var spot=route.steps().getFirst().spot();
        var p=spot.pos();
        if(!VisibleWater.chunkLoaded(mc.level,p)) return original;
        boolean water=mc.level.getBlockState(p).is(Blocks.WATER);
        if(!water && !spot.midair())return original;
        if(!spot.midair() && original instanceof BlockHitResult block && original.getType()==HitResult.Type.BLOCK
                && p.equals(SpongePlanner.placement(mc,block,true))) return original;
        var eye=mc.player.getEyePosition();
        var end=eye.add(mc.player.getViewVector(1).scale(mc.player.blockInteractionRange()));
        var entry=new AABB(p).clip(eye,end);
        if(entry.isEmpty() || !VisibleWater.loaded(mc.level,eye,entry.get())) return original;
        var point=entry.get();
        if(original.getType()==HitResult.Type.BLOCK && eye.distanceToSqr(original.getLocation())<=eye.distanceToSqr(point)
                || mc.level.clip(new ClipContext(eye,point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,mc.player))
                .getType()!=HitResult.Type.MISS) return original;
        var hit=new BlockHitResult(point,Direction.UP,p,false);
        // Block clicks through stale markers.
        if(water && p.equals(SpongePlanner.placement(mc,hit,true)))return hit;
        return BlockHitResult.miss(point,Direction.UP,p);
    }
}
