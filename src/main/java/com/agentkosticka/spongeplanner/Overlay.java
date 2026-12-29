package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class Overlay {
    private Overlay() {}

    public static void extract(LevelExtractor extractor, Frustum frustum, Vec3 eye) {
        if (Minecraft.getInstance().gui.hud.isHidden()) return;
        if (AreaPlanner.selected()) { AreaOverlay.extract(extractor, frustum); return; }
        var p = SpongePlanner.current();
        var settings = SpongePlanner.SETTINGS;
        var mc = Minecraft.getInstance();
        if (p == null || p.absorbed().isEmpty() || settings.opacity == 0 || !SpongePlanner.active(mc)) return;
        var origin = new AABB(p.placement());
        if (eye.distanceToSqr(origin.getCenter()) > 10 * 10) return;
        int alpha = Math.clamp(settings.opacity * 255 / 100, 1, 255);
        try (var collector = extractor.collectPerFrameMainThreadGizmos()) {
            for (BlockPos pos : p.absorbed()) {
                boolean edge = p.edges().contains(pos) && settings.showEdges;
                if (!edge && !settings.showWater) continue;
                var bounds = new AABB(pos).deflate(.04);
                if (!frustum.isVisible(bounds)) continue;
                int tint = edge ? 0xf19150 : 0x74c9f8;
                Gizmos.cuboid(bounds, GizmoStyle.strokeAndFill(color(tint, alpha), 1f, color(tint, Math.max(1, alpha / 5))));
            }
            if (!frustum.isVisible(origin)) return;
            Gizmos.cuboid(origin.inflate(.012), GizmoStyle.strokeAndFill(color(0xffda63, alpha), 2f, color(0xffda63, alpha / 3)));
        }
    }

    static void hud(GuiGraphicsExtractor gui) {
        if (AreaPlanner.selected()) { AreaOverlay.hud(gui); return; }
        var p = SpongePlanner.current();
        var settings = SpongePlanner.SETTINGS;
        var mc = Minecraft.getInstance();
        if (!settings.showLabel || !SpongePlanner.active(mc)) return;
        int x=gui.guiWidth()/2,y=gui.guiHeight()/2+13;
        int alpha=Math.max(180,settings.opacity*255/100);
        if (p==null || p.absorbed().isEmpty()) { surveyHint(mc,gui,x,y,alpha); return; }
        Component hint = null;
        if (SpongePlanner.suggestingNearby()) {
            var camera = mc.gameRenderer.mainCamera();
            var target = Vec3.atCenterOf(p.placement()).subtract(camera.position()).toVector3f();
            hint = SpongePlanner.text(aimKey(-target.dot(camera.leftVector()), target.dot(camera.upVector())));
        }
        if (!SpongePlanner.suggestingNearby() && AreaPlanner.aimStatus(mc,p.placement())==AreaPlanner.Aim.SNEAK)
            hint=SpongePlanner.text("area.sneak");
        if (p.partial()) {
            var partial = SpongePlanner.text("partial");
            hint = hint == null ? partial : hint.copy().append(" · ").append(partial);
        }
        if (hint != null) {
            gui.centeredText(mc.font, hint, x, y, color(0xffdf7c, alpha));
            y += mc.font.lineHeight + 1;
        }
        gui.centeredText(mc.font, SpongePlanner.text("counts", p.absorbed().size(), p.edges().size()),
                x, y, color(0xffffef, alpha));
        surveyHint(mc,gui,x,y+mc.font.lineHeight+2,alpha);
    }

    private static void surveyHint(Minecraft mc,GuiGraphicsExtractor gui,int x,int y,int alpha) {
        if (AreaPlanner.showSelectHint()) {
            var tip=SpongePlanner.text("area.prompt",SpongePlanner.areaKey.getTranslatedKeyMessage());
            if (mc.font.width(tip)<gui.guiWidth()-8) gui.centeredText(mc.font,tip,x,y,color(0xb9cfc5,alpha));
        }
    }

    static String aimKey(double right, double up) {
        // Eight compass sectors in screen space; don't reverse direction near a screen edge.
        double x = Math.abs(right), y = Math.abs(up);
        if (x + y < 1e-5) return "aim.there";
        if (y < x * .4142) return right < 0 ? "aim.left" : "aim.right";
        if (x < y * .4142) return up < 0 ? "aim.down" : "aim.up";
        return "aim." + (up < 0 ? "down_" : "up_") + (right < 0 ? "left" : "right");
    }

    private static int color(int rgb, int alpha) { return alpha << 24 | rgb; }
}
