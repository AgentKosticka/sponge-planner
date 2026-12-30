package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import com.agentkosticka.spongeplanner.HudPanel.Row;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

final class AreaOverlay {
    private static final int GOLD = 0xffda63, SEA = 0x7ad8d2, WATER = 0x74c9f8,
            AMBER = 0xf19150, CHALK = 0xe9ece3, MINT = 0xb9cfc5;
    private static int color(int rgb, int a) { return a << 24 | rgb; }

    static void extract(LevelExtractor extractor, Frustum frustum) {
        var mc = Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.gui.screen()!=null || mc.gui.hud.isHidden()) return;
        var r = AreaPlanner.result();
        var s = SpongePlanner.SETTINGS;
        var guide=AreaPlanner.construction();
        if (s.opacity==0 || guide==null && (r==null || !SpongePlanner.active(mc))) return;
        int a = s.opacity*255/100;
        try (var collector = extractor.collectPerFrameMainThreadGizmos()) {
            if (guide!=null) {
                for (BlockPos p:guide.unfinished()) wallMarker(p,frustum,a);
                return;
            }
            if (s.showBoundary) {
                int count = 0;
                for (var edge : r.lines()) {
                    Vec3 from = edge.alongX() ? new Vec3(edge.from(),edge.y(),edge.across()) : new Vec3(edge.across(),edge.y(),edge.from());
                    Vec3 to = edge.alongX() ? new Vec3(edge.to(),edge.y(),edge.across()) : new Vec3(edge.across(),edge.y(),edge.to());
                    if (frustum.isVisible(new AABB(from,to).inflate(.02))) {
                        Gizmos.line(from,to,color(edge.open() ? AMBER : SEA,a),1.5f);
                        if (++count == 480) break;
                    }
                }
            }
            if (r.modeled() != null) {
                for (BlockPos p : r.modeled().blocks()) {
                    wallMarker(p,frustum,a);
                }
            }
            if (r.steps().isEmpty()) return;
            for (var face : r.faces()) {
                if (face.risk() ? !s.showEdges : !s.showWater) continue;
                if (frustum.isVisible(new AABB(face.lo(),face.hi()).inflate(.02))) {
                    int c = face.risk() ? AMBER : WATER;
                    Gizmos.rect(face.lo(),face.hi(),face.side(),GizmoStyle.fill(color(c,Math.max(1,a/(face.risk()?2:3)))));
                }
            }
            var markers=RouteDisplay.marked(r,s.showRoute);
            for (int i = markers.size()-1; i >= 0; i--) {
                var p = markers.get(i).spot().pos(); var b = new AABB(p).inflate(.016);
                if (!frustum.isVisible(b)) continue;
                int c = i == 0 ? GOLD : CHALK;
                Gizmos.cuboid(b,GizmoStyle.strokeAndFill(color(c,a),i==0?3f:1.5f,color(c,Math.max(1,a/(i==0?3:7)))));
                double x = p.getX()+.5, y = p.getY()+1.035, z = p.getZ()+.5;
                if (i==0) {
                    var cameraLeft=mc.gameRenderer.mainCamera().leftVector();
                    Vec3 half=new Vec3(cameraLeft.x(),0,cameraLeft.z()).normalize().scale(.15);
                    var tip=new Vec3(x,y+.08,z);
                    var wings=tip.add(0,.17,0);
                    Gizmos.line(wings.subtract(half),tip,color(GOLD,a),3f);
                    Gizmos.line(tip,wings.add(half),color(GOLD,a),3f);
                }
                if (i==0 && r.modeled()==null) {
                    var spot=r.steps().getFirst().spot();
                    var normal=Vec3.atCenterOf(spot.pos()).subtract(Vec3.atCenterOf(spot.support()));
                    var center=spot.hit().add(normal.scale(.025));
                    var horizontal=Math.abs(normal.x)>.5 ? new Vec3(0,0,.135) : new Vec3(.135,0,0);
                    var vertical=normal.cross(horizontal);
                    Gizmos.line(center.subtract(horizontal),center.add(horizontal),color(CHALK,a),2f);
                    Gizmos.line(center.subtract(vertical),center.add(vertical),color(CHALK,a),2f);
                }
                // Depth-tested numbers fit on the top face, even when many sites
                // are marked. The chevron and heavier yellow cube identify the next click.
                orderNumber(mc,new Vec3(x,y,z),i+1,c,a);
            }
        }
    }

    private static final double[][] NUMBER_SEGMENTS={
            {-.18,-.28,.18,-.28}, {.18,-.28,.18,0}, {.18,0,.18,.28},
            {-.18,.28,.18,.28}, {-.18,0,-.18,.28}, {-.18,-.28,-.18,0}, {-.18,0,.18,0}
    };
    private static void orderNumber(Minecraft mc,Vec3 center,int digit,int rgb,int a) {
        var left=mc.gameRenderer.mainCamera().leftVector();
        var right=new Vec3(-left.x(),0,-left.z()).normalize();
        var down=new Vec3(-right.z,0,right.x);
        if(right.lengthSqr()<.5) { right=new Vec3(1,0,0); down=new Vec3(0,0,1); }
        int total=RouteDisplay.digits(digit); double scale=total==1?1:.76;
        for(int d=0;d<total;d++) {
            var base=center.add(right.scale((d-(total-1)*.5)*.36));
            for(int i=0;i<NUMBER_SEGMENTS.length;i++) if(RouteDisplay.segment(RouteDisplay.digit(digit,d),i)) {
                var s=NUMBER_SEGMENTS[i];
                Vec3 from=base.add(right.scale(s[0]*scale)).add(down.scale(s[1]*scale));
                Vec3 to=base.add(right.scale(s[2]*scale)).add(down.scale(s[3]*scale));
                Gizmos.line(from,to,color(rgb,a),digit==1?3f:2.4f);
            }
        }
    }

    private static void wallMarker(BlockPos p,Frustum frustum,int a) {
        var b=new AABB(p).deflate(.015);
        if (!frustum.isVisible(b)) return;
        Gizmos.cuboid(b,GizmoStyle.strokeAndFill(color(AMBER,a),2f,color(AMBER,Math.max(1,a/3))));
        // The X lies on the upper face, where it stays visible above water.
        double y=b.maxY+.02;
        Gizmos.line(new Vec3(b.minX,y,b.minZ),new Vec3(b.maxX,y,b.maxZ),color(AMBER,a),2.2f);
        Gizmos.line(new Vec3(b.minX,y,b.maxZ),new Vec3(b.maxX,y,b.minZ),color(AMBER,a),2.2f);
    }

    static void hud(GuiGraphicsExtractor gui) {
        var mc = Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.gui.screen()!=null || mc.gui.hud.isHidden()) return;
        var s = SpongePlanner.SETTINGS;
        var guide=AreaPlanner.construction();
        if (!s.showLabel || s.opacity==0 || guide==null && !SpongePlanner.active(mc)) return;
        var r = AreaPlanner.result();
        var rows = new ArrayList<Row>();
        Component key = SpongePlanner.areaKey.getTranslatedKeyMessage();
        if (guide!=null) {
            rows.add(row(AMBER,"area.building"));
            var forecast=AreaPlanner.constructionForecast();
            if(forecast!=null) rows.add(row(CHALK,"area.sponges_after_wall",forecast.steps().size()));
            if (!guide.unfinished().isEmpty()) rows.add(row(CHALK,"area.wall_left",guide.unfinished().size()));
            if (guide.unseen()>0) rows.add(row(MINT,"area.wall_hidden",guide.unseen()));
            if (guide.unfinished().isEmpty() && guide.unseen()==0) rows.add(row(CHALK,"area.wall_done"));
            rows.add(clearRow(key));
        } else if (r == null) {
            rows.add(row(SEA,AreaPlanner.distant()?"area.distant":AreaPlanner.unavailable()?"area.unavailable":"area.scanning"));
            rows.add(clearRow(key));
        } else {
            boolean trial = r.modeled()!=null;
            if(!trial && r.pockets()>1) rows.add(row(SEA,"area.pockets",r.pockets(),r.pocket().size()));
            else rows.add(row(trial?AMBER:SEA,trial?"area.hypothetical":"area.header",r.pocket().size()));
            rows.add(row(CHALK,RouteDisplay.countKey(r,AreaPlanner.remembered()),r.steps().size()));
            if(r.drainage()!=null) rows.add(row(CHALK,"area.sources_flows",r.drainage().sources(),r.drainage().flowing()));
            if (trial) rows.add(row(AMBER,r.modeled().blocks().size()==1?"area.wall_one":"area.wall",r.modeled().blocks().size()));
            if (r.pocket().isEmpty()) rows.add(row(CHALK,r.partial()?"area.lost":"area.dry"));
            else if (r.steps().isEmpty()) {
                if(r.drainage()!=null && r.drainage().sources()==0)
                    rows.add(row(r.unplanned()==0?CHALK:AMBER,r.unplanned()==0?"area.natural_only":"area.source_unknown"));
                else if(r.drainage()!=null&&r.drainage().natural()>0) rows.add(row(AMBER,"area.wait_flow"));
                else rows.add(row(AMBER,"area.reposition"));
            }
            else {
                var next = r.steps().getFirst();
                String action=trial?"area.after":navigation(mc,next.spot());
                rows.add(new Row(SpongePlanner.text(action).copy().append(" · ").append(SpongePlanner.text("area.count",next.totalDry())),GOLD));
                if(!next.settling().isEmpty())rows.add(row(CHALK,"area.settling",next.settling().size()));
            }
            if(r.unplanned()>0) rows.add(row(AMBER,"area.uncovered",r.unplanned()));
            if (r.open()) rows.add(row(AMBER,"area.open"));
            if(AreaPlanner.remembered()) rows.add(row(AMBER,"area.remembered"));
            else if (!r.open() && r.partial()) rows.add(row(AMBER,"partial"));
            if(r.refill()) rows.add(row(AMBER,r.drainage()!=null&&r.drainage().renewalRisk()?"area.renewal_risk":"area.refill_notice"));
            if (AreaPlanner.keyReady() && (r.modeled()!=null || s.showDivider && r.suggestion()!=null)) {
                var combination = mc.options.keyShift.getTranslatedKeyMessage().copy().append("+").append(key);
                rows.add(r.modeled()!=null ? row(MINT,"area.live",combination) :
                        row(MINT,"area.try_divider",combination,r.suggestion().blocks().size()));
            } else rows.add(clearRow(key));
        }
        // A small screen-space reticle stays legible through transparent water. Ray-check
        // the intended surface each frame; never put the reticle over a solid obstruction.
        if (guide!=null || r!=null && r.modeled()!=null) {
            var wall=guide!=null?guide.unfinished():r.modeled().blocks();
            var slot=visibleWallMark(mc,wall);
            if(slot!=null) reticle(mc,gui,Vec3.atCenterOf(slot),AMBER);
        } else if (r!=null && !r.steps().isEmpty()) {
            var spot=r.steps().getFirst().spot(); var eye=mc.player.getEyePosition();
            if (VisibleWater.loaded(mc.level,eye,spot.hit())) {
                var hit=mc.level.clip(new net.minecraft.world.level.ClipContext(eye,spot.hit(),
                        net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,mc.player));
                if (hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(spot.support()))
                    reticle(mc,gui,hit.getLocation(),GOLD);
            }
        }
        if(guide==null && r!=null) routeBadges(mc,gui,r);
        panel(mc,gui,rows);
    }

    static String navigation(Minecraft mc,DrainRoute.Spot spot) {
        var aim=AreaPlanner.aimStatus(mc,spot.pos());
        if (aim==AreaPlanner.Aim.SNEAK) return "area.sneak";
        if (aim==AreaPlanner.Aim.READY) return "area.aimed";
        var camera=mc.gameRenderer.mainCamera();
        var dir=spot.hit().subtract(camera.position()).toVector3f();
        if (dir.dot(camera.forwardVector())<0) return "area.turn";
        String towards=Overlay.aimKey(-dir.dot(camera.leftVector()),dir.dot(camera.upVector()));
        if (project(mc,spot.hit())==null) return towards;
        if (!mc.player.isWithinBlockInteractionRange(spot.pos(),0) || mc.player.getEyePosition().distanceToSqr(spot.hit())
                >Math.pow(mc.player.blockInteractionRange(),2)+1e-5) return "area.move";
        return towards;
    }

    static BlockPos visibleWallMark(Minecraft mc,java.util.Collection<BlockPos> wall) {
        var eye=mc.player.getEyePosition(); BlockPos chosen=null; double distance=Double.POSITIVE_INFINITY;
        for(var p:wall) {
            var center=Vec3.atCenterOf(p); double d=center.distanceToSqr(eye);
            if (d>=distance || project(mc,center)==null || !VisibleWater.canSee(mc.level,mc.player,eye,p)) continue;
            chosen=p; distance=d;
        }
        return chosen;
    }

    private static Vec3 project(Minecraft mc,Vec3 point) {
        var camera=mc.gameRenderer.mainCamera();
        if(point.subtract(camera.position()).toVector3f().dot(camera.forwardVector())<=0) return null;
        var ndc=mc.gameRenderer.projectPointToScreen(point);
        return Double.isFinite(ndc.x) && Double.isFinite(ndc.y) && Math.abs(ndc.x)<1 && Math.abs(ndc.y)<1 ? ndc : null;
    }

    private static void reticle(Minecraft mc,GuiGraphicsExtractor gui,Vec3 point,int rgb) {
        var ndc=project(mc,point); if(ndc==null) return;
        float x=(float)((ndc.x+1)*gui.guiWidth()*.5),y=(float)((1-ndc.y)*gui.guiHeight()*.5);
        int a=SpongePlanner.SETTINGS.opacity*255/100;
        int border=color(0x201e18,a), ink=color(rgb,a);
        var pose=gui.pose(); pose.pushMatrix();
        try {
            pose.translate(x,y);
            for(int i=-1;i<=1;i+=2) {
                int dx=i*5,dy=i*5;
                gui.fill(dx-1,-2,dx+2,3,border); gui.fill(dx,-1,dx+1,2,ink);
                gui.fill(-2,dy-1,3,dy+2,border); gui.fill(-1,dy,2,dy+1,ink);
            }
        } finally { pose.popMatrix(); }
    }

    private record Badge(float x,float y,int width,int height) {
        boolean overlaps(Badge b) { return x<b.x+b.width && x+width>b.x && y<b.y+b.height && y+height>b.y; }
    }

    static Vec3 visibleRoutePoint(Minecraft mc,BlockPos p) {
        var eye=mc.gameRenderer.mainCamera().position(); var point=Vec3.atCenterOf(p).add(0,.52,0);
        var ndc=project(mc,point); if(ndc==null || !VisibleWater.loaded(mc.level,eye,point)) return null;
        var hit=mc.level.clip(new net.minecraft.world.level.ClipContext(eye,point,
                net.minecraft.world.level.ClipContext.Block.VISUAL,net.minecraft.world.level.ClipContext.Fluid.NONE,mc.player));
        return hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && !hit.getBlockPos().equals(p)?null:ndc;
    }

    /** Keep order legible through transparent water, not through an opaque wall. */
    private static void routeBadges(Minecraft mc,GuiGraphicsExtractor gui,DrainRoute.Result r) {
        var markers=RouteDisplay.marked(r,SpongePlanner.SETTINGS.showRoute);
        var placed=new ArrayList<Badge>(markers.size());
        int a=SpongePlanner.SETTINGS.opacity*255/100;
        for(int i=0;i<markers.size();i++) {
            var ndc=visibleRoutePoint(mc,markers.get(i).spot().pos()); if(ndc==null) continue;
            String number=Integer.toString(i+1); int w=mc.font.width(number)+4,h=mc.font.lineHeight+2;
            // Projected coordinates belong to the render-frame camera. Preserve the
            // fractional GUI offset so scaled glyphs don't jump by a whole GUI pixel.
            float x=(float)((ndc.x+1)*gui.guiWidth()*.5-w*.5),y=(float)((1-ndc.y)*gui.guiHeight()*.5-h-3);
            var b=new Badge(x,y,w,h);
            if(x<0 || y<0 || x+w>gui.guiWidth() || y+h>gui.guiHeight() || placed.stream().anyMatch(b::overlaps)) continue;
            placed.add(b);
            int ink=i==0?GOLD:CHALK;
            var pose=gui.pose(); pose.pushMatrix();
            try {
                pose.translate(x,y);
                gui.fill(0,0,w,h,color(0x171b1b,a));
                gui.fill(0,0,w,1,color(ink,a));
                gui.text(mc.font,number,2,2,color(ink,a),false);
            } finally { pose.popMatrix(); }
        }
    }

    private static Row clearRow(Component key) {
        return AreaPlanner.keyReady()?row(MINT,"area.clear",key):row(MINT,"area.bind");
    }

    private static Row row(int c,String key,Object... values) { return new Row(SpongePlanner.text(key,values),c); }

    private static void panel(Minecraft mc,GuiGraphicsExtractor gui,List<Row> rows) {
        HudPanel.paint(gui,mc.font,rows,SpongePlanner.SETTINGS.hudPosition());
    }
}
