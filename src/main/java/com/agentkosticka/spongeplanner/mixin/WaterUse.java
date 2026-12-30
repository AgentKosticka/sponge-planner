package com.agentkosticka.spongeplanner.mixin;

import com.agentkosticka.spongeplanner.WaterClick;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
abstract class WaterUse {
    @ModifyExpressionValue(method="startUseItem", at=@At(value="FIELD",
            target="Lnet/minecraft/client/Minecraft;hitResult:Lnet/minecraft/world/phys/HitResult;"))
    private HitResult spongePlanner$water(HitResult original) {
        return WaterClick.target((Minecraft)(Object)this,original);
    }
}
