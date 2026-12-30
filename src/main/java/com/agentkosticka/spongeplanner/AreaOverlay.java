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

import java.util.ArrayList;

final class AreaOverlay {
    private static final int GOLD = 0xffda63, SEA = 0x7ad8d2, WATER = 0x74c9f8,
            AMBER = 0xf19150, CHALK = 0xe9ece3;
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
                    if (frustum.isVisible(new AABB(from,to).inflate(.02)) && VisibleWater.loaded(mc.level,from,to)) {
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
                if (frustum.isVisible(new AABB(face.lo(),face.hi()).inflate(.02)) && VisibleWater.loaded(mc.level,face.lo(),face.hi())) {
                    int c = face.risk() ? AMBER : WATER;
                    Gizmos.rect(face.lo(),face.hi(),face.side(),GizmoStyle.fill(color(c,Math.max(1,a/(face.risk()?2:3)))));
                }
            }
            var markers=RouteDisplay.marked(r,s.showRoute);
            for (int i = markers.size()-1; i >= 0; i--) {
                var p = markers.get(i).spot().pos(); var b = new AABB(p).inflate(.016);
                if (!frustum.isVisible(b) || !VisibleWater.chunkLoaded(mc.level,p)) continue;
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
                    var vertical=spot.midair()?new Vec3(0,.135,0):normal.cross(horizontal);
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
        int total=RouteDisplay.digits(digit); double scale=Math.min(1,1.52/total);
        for(int d=0;d<total;d++) {
            var base=center.add(right.scale((d-(total-1)*.5)*.47*scale));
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
        if (!frustum.isVisible(b) || !VisibleWater.chunkLoaded(Minecraft.getInstance().level,p)) return;
        Gizmos.cuboid(b,GizmoStyle.strokeAndFill(color(AMBER,a),2f,color(AMBER,Math.max(1,a/3))));
        // The X lies on the upper face, where it stays visible above water.
        double y=b.maxY+.02;
        Gizmos.line(new Vec3(b.minX,y,b.minZ),new Vec3(b.maxX,y,b.maxZ),color(AMBER,a),2.2f);
        Gizmos.line(new Vec3(b.minX,y,b.maxZ),new Vec3(b.maxX,y,b.minZ),color(AMBER,a),2.2f);
    }

    private static final net.minecraft.world.item.ItemStack SPONGE_ICON =
            new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SPONGE);

    private static void drawProgress(GuiGraphicsExtractor gui) {
        float cx=gui.guiWidth()*.5f, cy=gui.guiHeight()*.5f-18;
        var pose=gui.pose();
        pose.pushMatrix().translate(cx-12,cy-6).scale(.75f);
        gui.fakeItem(SPONGE_ICON,0,0);
        pose.popMatrix();
        float angle=(float)(Math.TAU*Math.floorMod(System.nanoTime(),850_000_000L)/850_000_000L);
        pose.pushMatrix().translate(cx+7,cy).rotate(angle);
        for(int i=0;i<8;i++){
            gui.fill(-1,-6,1,-2,0xa0142028);
            gui.fill(-1,-5,1,-3,((255-25*i)<<24)|0xe8f5fb);
            pose.rotate((float)(-Math.PI/4));
        }
        pose.popMatrix();
    }

    static void hud(GuiGraphicsExtractor gui) {
        var mc = Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.gui.screen()!=null || mc.gui.hud.isHidden()) return;
        var s = SpongePlanner.SETTINGS;
        if(AreaPlanner.computing() && s.opacity>0 && SpongePlanner.active(mc) && mc.options.getCameraType().isFirstPerson())
            drawProgress(gui);
        var guide=AreaPlanner.construction();
        if (!s.showLabel || s.opacity==0 || guide==null && !SpongePlanner.active(mc)) return;
        var r = AreaPlanner.result();
        var rows=HudFeedback.areaRows(guide==null?r:AreaPlanner.constructionForecast(),
                AreaPlanner.remembered()||AreaPlanner.refreshing(),AreaPlanner.projected());
        // Check line of sight to the reticle.
        if (guide!=null || r!=null && r.modeled()!=null) {
            var wall=guide!=null?guide.unfinished():r.modeled().blocks();
            var slot=visibleWallMark(mc,wall);
            if(slot!=null) reticle(mc,gui,Vec3.atCenterOf(slot),AMBER);
        } else if (r!=null && !r.steps().isEmpty()) {
            var spot=r.steps().getFirst().spot(); var eye=mc.player.getEyePosition();
            tracer(mc,gui,Vec3.atCenterOf(spot.pos()));
            if (VisibleWater.loaded(mc.level,eye,spot.hit())) {
                var hit=mc.level.clip(new net.minecraft.world.level.ClipContext(eye,spot.hit(),
                        net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,mc.player));
                if (spot.midair() && hit.getType()==net.minecraft.world.phys.HitResult.Type.MISS)
                    reticle(mc,gui,spot.hit(),GOLD);
                else if (hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(spot.support()))
                    reticle(mc,gui,hit.getLocation(),GOLD);
            }
        }
        if(guide==null && r!=null) routeBadges(mc,gui,r);
        if(!rows.isEmpty()) HudPanel.paint(gui,mc.font,rows,s.hudPosition());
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

    private static void tracer(Minecraft mc,GuiGraphicsExtractor gui,Vec3 target){
        var camera=mc.gameRenderer.mainCamera();
        var delta=target.subtract(camera.position()).toVector3f();
        float halfW=gui.guiWidth()*.5f,halfH=gui.guiHeight()*.5f;
        boolean behind=delta.dot(camera.forwardVector())<=.001f;
        var ndc=behind?null:mc.gameRenderer.projectPointToScreen(target);
        double dx=behind?-delta.dot(camera.leftVector()):ndc.x*halfW;
        double dy=behind?-delta.dot(camera.upVector()):-ndc.y*halfH;
        if(!Double.isFinite(dx)||!Double.isFinite(dy))return;
        if(behind && Math.hypot(dx,dy)<.001)dx=1;
        double edge=Math.max(Math.abs(dx)/Math.max(1,halfW-6),Math.abs(dy)/Math.max(1,halfH-6));
        if(behind || edge>1){dx/=edge;dy/=edge;}
        int length=(int)Math.round(Math.hypot(dx,dy));
        if(length<=9)return;
        var pose=gui.pose();
        pose.pushMatrix();
        try{
            pose.translate(halfW,halfH);
            pose.rotate((float)Math.atan2(dy,dx));
            pose.translate(0,-.5f);
            int alpha=Math.min(255,SpongePlanner.SETTINGS.opacity*4);
            gui.fill(7,-1,length,2,color(0x291e00,alpha/2));
            gui.fill(7,0,length,1,color(0xffdf36,alpha));
            gui.fill(length-2,-1,length+1,2,color(0xffdf36,alpha));
        }finally{pose.popMatrix();}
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

    /** Numbered markers visible through water. */
    private static void routeBadges(Minecraft mc,GuiGraphicsExtractor gui,DrainRoute.Result r) {
        var markers=RouteDisplay.marked(r,SpongePlanner.SETTINGS.showRoute);
        var placed=new ArrayList<Badge>(markers.size());
        int a=SpongePlanner.SETTINGS.opacity*255/100;
        for(int i=0;i<markers.size();i++) {
            var ndc=visibleRoutePoint(mc,markers.get(i).spot().pos()); if(ndc==null) continue;
            String number=Integer.toString(i+1); int w=mc.font.width(number)+4,h=mc.font.lineHeight+2;
            // Fractional offsets keep scaled text steady as the camera moves.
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

}
