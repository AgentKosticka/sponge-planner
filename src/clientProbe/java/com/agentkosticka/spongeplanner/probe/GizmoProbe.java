package com.agentkosticka.spongeplanner.probe;

import com.agentkosticka.spongeplanner.GameProbe;
import com.agentkosticka.spongeplanner.RouteGameProbe;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.GizmoProperties;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Gizmos.class)
abstract class GizmoProbe {
    @Inject(method = "cuboid(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/gizmos/GizmoStyle;)Lnet/minecraft/gizmos/GizmoProperties;", at = @At("RETURN"))
    private static void submitted(AABB box, GizmoStyle style, CallbackInfoReturnable<GizmoProperties> info) {
        com.agentkosticka.spongeplanner.DividerGameProbe.mark(box,style.stroke());
        GameProbe.mark(style.stroke()); RouteGameProbe.mark(box,style.stroke());
    }
}
