package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Real connected multi-site pool; observes submitted world markers and drawn HUD text. */
public final class RouteGameProbe {
    private static final boolean ENABLED=Boolean.getBoolean("sponge.routeProbe");
    private static final int GOLD=0xffda63, CHALK=0xe9ece3;
    private static final Map<BlockPos,Integer> marks=new LinkedHashMap<>();
    private static String label;
    private static int frame;
    private int tick, phase, changed, goodFrames, surveyCount, oldCount;
    private volatile BlockPos origin;
    private volatile Throwable error;
    private volatile boolean placed;
    private DrainRoute.Result locked;
    private BlockPos first;
    private static void require(boolean valid,String message) { if(!valid) throw new AssertionError(message); }
    public static void beginFrame() { if(ENABLED) { marks.clear(); frame++; } }
    public static void mark(AABB box,int color) {
        if(!ENABLED || ((color&0xffffff)!=GOLD && (color&0xffffff)!=CHALK)) return;
        marks.put(BlockPos.containing(box.getCenter()),color);
    }
    public static void countLabel(String text) { if(ENABLED && (text.startsWith("Sponges needed:") || text.startsWith("Sponges planned:"))) label=text; }
    private static void click(KeyMapping key) { KeyMapping.click(InputConstants.getKey(key.saveString())); }
    private static void aim(Minecraft mc,Vec3 to) {
        Vec3 a=to.subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-a.x,a.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(a.y,Math.hypot(a.x,a.z))));
    }
    private static void screenshot(Minecraft mc,String name) { Screenshot.grab(mc.gameDirectory,name+".png",mc.gameRenderer.mainRenderTarget(),1,msg->{}); }
    private static String expectedLabel(DrainRoute.Result r) { return SpongePlanner.text(RouteDisplay.countKey(r,AreaPlanner.remembered()),r.steps().size()).getString(); }
    private static boolean matches(DrainRoute.Result r,boolean later,int opacity) {
        Set<BlockPos> expected=new HashSet<>(); int alpha=opacity*255/100;
        for(var step:RouteDisplay.marked(r,later)) expected.add(step.spot().pos());
        if(!marks.keySet().equals(expected) || !Objects.equals(label,expectedLabel(r))) return false;
        for(var entry:marks.entrySet()) {
            int rgb=entry.getKey().equals(r.steps().getFirst().spot().pos())?GOLD:CHALK;
            require((entry.getValue()&0xffffff)==rgb,"wrong next/later color at "+entry.getKey());
            require(entry.getValue()>>>24==alpha,"marker did not honor configured opacity");
        }
        return true;
    }
    void update(Minecraft mc) {
        tick++; require(tick<1100,"route probe timed out in phase "+phase+" label="+label+" marks="+marks.size());
        if(error!=null) throw new AssertionError("route fixture",error);
        var server=Objects.requireNonNull(mc.getSingleplayerServer());var id=mc.player.getUUID();
        if(tick==30) server.execute(()-> {
            try {
                var sp=server.getPlayerList().getPlayer(id); var level=sp.level();
                var o=new BlockPos(Integer.getInteger("sponge.fixtureX",-8),sp.blockPosition().getY()+24,Integer.getInteger("sponge.fixtureZ",0));
                for(int x=-10;x<=10;x++)for(int z=-10;z<=10;z++) {
                    var p=o.offset(x,0,z); boolean rim=Math.abs(x)==10||Math.abs(z)==10;
                    level.setBlock(p.below(),Blocks.PRISMARINE_BRICKS.defaultBlockState(),2);
                    level.setBlock(p,(rim?Blocks.DARK_PRISMARINE:Blocks.WATER).defaultBlockState(),2);
                }
                sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,32)); sp.inventoryMenu.broadcastChanges();
                sp.getAbilities().flying=true; sp.onUpdateAbilities(); sp.teleportTo(o.getX()+.5,o.getY()+13,o.getZ()+.5); origin=o;
            } catch(Throwable t) { error=t; }
        });
        if(origin==null)return;
        if(mc.player.getAbilities().mayfly && !mc.player.getAbilities().flying) { mc.player.getAbilities().flying=true; mc.player.onUpdateAbilities(); }
        var r=AreaPlanner.result();
        if(tick%60==0) System.out.printf("ROUTE phase=%d t=%d selected=%b pocket=%s steps=%s marks=%d frame=%d label=%s%n",phase,tick,AreaPlanner.selected(),r==null?"-":r.pocket().size(),r==null?"-":r.steps().size(),marks.size(),frame,label);
        if(phase==0) {
            if(Math.abs(mc.player.getY()-(origin.getY()+13))>.25) {
                if(tick%12==0) server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+.5,origin.getY()+13,origin.getZ()+.5));return;
            }
            aim(mc,Vec3.atCenterOf(origin));
            if(tick>50 && mc.player.getMainHandItem().is(Items.SPONGE) && AreaPlanner.showSelectHint()) { click(SpongePlanner.areaKey); phase=1; changed=tick; }
        } else if(phase==1 && r!=null) {
            require(r.pocket().size()>=340,"big pool survey incomplete: "+r.pocket().size());
            require(r.steps().size()>=4,"route has fewer than four sites: "+r.steps().size());
            locked=r; surveyCount=AreaPlanner.surveyCount(); oldCount=r.steps().size(); first=r.steps().getFirst().spot().pos();
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+.5,origin.getY()+21,origin.getZ()+.5));
            phase=2;changed=tick;goodFrames=0;
        } else if(phase==2) {
            aim(mc,Vec3.atCenterOf(origin));
            require(r==locked && AreaPlanner.surveyCount()==surveyCount,"viewpoint replaced route");
            if(tick>changed+12 && matches(r,true,SpongePlanner.SETTINGS.opacity) && mc.levelRenderer.isSectionCompiledAndVisible(origin,800)) {
                if(++goodFrames<12)return;
                System.out.printf("ROUTE ALL: %d distinct rendered blocks; one next gold; exact displayed count %s%n",marks.size(),label);
                screenshot(mc,"01-all-sponges"); SpongePlanner.SETTINGS.showRoute=false; phase=3;changed=tick;goodFrames=0;
            }
        } else if(phase==3 && tick>changed+4) {
            require(r==locked && AreaPlanner.surveyCount()==surveyCount,"marker toggle recomputed route");
            if(matches(r,false,SpongePlanner.SETTINGS.opacity)) {
                System.out.println("ROUTE CONFIG: hide later sites keeps gold next and unchanged full count");
                screenshot(mc,"02-next-only"); SpongePlanner.SETTINGS.showRoute=true; SpongePlanner.SETTINGS.opacity=70;
                phase=4;changed=tick;goodFrames=0;
            }
        } else if(phase==4 && tick>changed+4) {
            require(r==locked && AreaPlanner.surveyCount()==surveyCount,"opacity changed route");
            if(matches(r,true,70) && ++goodFrames>=5) {
                screenshot(mc,"03-all-opacity");
                var spot=r.steps().getFirst().spot();
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(spot.pos().getX()+.5,spot.pos().getY()+2,spot.pos().getZ()+.5));
                phase=5;changed=tick;
            }
        } else if(phase==5 && r==locked) {
            aim(mc,r.steps().getFirst().spot().hit());
            if(tick>changed+5 && AreaPlanner.aimingAtNext(mc,first)) { click(mc.options.keyUse);phase=6;changed=tick; }
        } else if(phase==6) {
            if(tick%3==0) server.execute(()->placed=server.getPlayerList().getPlayer(id).level().getBlockState(first).is(Blocks.WET_SPONGE));
            if(placed && r!=null && r!=locked && AreaPlanner.surveyCount()>surveyCount && !r.steps().isEmpty()) {
                require(r.steps().stream().noneMatch(step->step.spot().pos().equals(first)),"old occupied sponge remains in plan");
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+.5,origin.getY()+21,origin.getZ()+.5));
                phase=7;changed=tick;goodFrames=0;
            }
        } else if(phase==7 && r!=null && !r.steps().isEmpty()) {
            aim(mc,Vec3.atCenterOf(origin));
            if(tick>changed+20 && matches(r,true,70) && ++goodFrames>=6) {
                require(!marks.containsKey(first),"clicked sponge still marked");
                System.out.printf("ROUTE AFTER: real sponge placed; old first gone; %d new spots from %d initial; HUD %s%n",marks.size(),oldCount,label);
                screenshot(mc,"04-after-sponge");
                System.out.println("SPONGE PROBE PASS: all route sites and count, next-only, opacity, pinned view, real replan");
                phase=8;mc.stop();
            }
        }
    }
}
