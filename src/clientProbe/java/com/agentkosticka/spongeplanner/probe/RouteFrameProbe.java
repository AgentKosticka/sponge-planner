package com.agentkosticka.spongeplanner.probe;
import com.agentkosticka.spongeplanner.RouteGameProbe;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(LevelExtractor.class)
abstract class RouteFrameProbe {
    @Inject(method="extractVisibleEntities",at=@At("HEAD"))
    private void startFrame(CallbackInfo ci) { RouteGameProbe.beginFrame(); }
}
