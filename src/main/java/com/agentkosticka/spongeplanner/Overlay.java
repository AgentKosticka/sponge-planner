package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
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
            if (settings.showLabel) {
                String label = SpongePlanner.text("counts", p.absorbed().size(), p.edges().size()).getString();
                if (SpongePlanner.suggestingNearby()) label = SpongePlanner.text("aim_here", label).getString();
                if (p.partial()) label += SpongePlanner.text("partial").getString();
                Gizmos.billboardText(label, Vec3.atCenterOf(p.placement()).add(0, .8, 0),
                        net.minecraft.gizmos.TextGizmo.Style.forColorAndCentered(color(0xffe6a3, Math.max(100, alpha))).withScale(.20f));
            }
        }
    }

    private static int color(int rgb, int alpha) { return alpha << 24 | rgb; }
}
