package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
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
        var key=SpongePlanner.areaKey.getTranslatedKeyMessage();
        var rows=HudFeedback.spotRows(p,SpongePlanner.suggestingNearby(),key,AreaPlanner.keyReady());
        int lineHeight=mc.font.lineHeight+2,wrap=Math.max(1,gui.guiWidth()-8);
        int lines=0;
        for(var row:rows) lines+=mc.font.width(row.text())<=wrap?1:mc.font.split(row.text(),wrap).size();
        y=Math.max(0,Math.min(y,gui.guiHeight()-lines*lineHeight));
        for(var row:rows) {
            if(mc.font.width(row.text())<=gui.guiWidth()-8) {
                if(y+mc.font.lineHeight>gui.guiHeight()) break;
                gui.centeredText(mc.font,row.text(),x,y,color(row.color(),alpha)); y+=mc.font.lineHeight+2;
            } else for(var line:mc.font.split(row.text(),Math.max(1,gui.guiWidth()-8))) {
                if(y+mc.font.lineHeight>gui.guiHeight()) break;
                gui.centeredText(mc.font,line,x,y,color(row.color(),alpha)); y+=mc.font.lineHeight+2;
            }
        }
    }

    private static int color(int rgb, int alpha) { return alpha << 24 | rgb; }
}
