package com.agentkosticka.spongeplanner.mixin;

import com.agentkosticka.spongeplanner.Overlay;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
abstract class PreviewRenderer {
    @Inject(method = "extractVisibleEntities", at = @At("TAIL"))
    private void spongePlanner$preview(Camera camera, Frustum frustum, DeltaTracker time, LevelRenderState state, CallbackInfo ci) {
        Overlay.extract((LevelExtractor) (Object) this, frustum, camera.position());
    }
}
