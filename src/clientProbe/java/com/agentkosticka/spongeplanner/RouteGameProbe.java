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
    private static final boolean PARTITION=Boolean.getBoolean("sponge.partitionProbe");
    private static final boolean WATER_CLICK=Boolean.getBoolean("sponge.waterClickProbe");
    private static final int HALF=WATER_CLICK?2:Integer.getInteger("sponge.poolHalf",9);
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
    private DrainRoute.Divider partitionWall;
    private Set<BlockPos> partitionNear;
    private Map<BlockPos,Integer> expectedStates=Map.of();
    private volatile boolean equilibriumMatched;
    private long waitTicks;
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
    private static String expectedLabel(DrainRoute.Result r) { return SpongePlanner.text(RouteDisplay.countKey(r,AreaPlanner.remembered()||AreaPlanner.projected()||AreaPlanner.refreshing()),r.steps().size()).getString(); }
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
    private static boolean matchesActual(net.minecraft.server.level.ServerLevel level,Map<BlockPos,Integer> expected){
        for(var e:expected.entrySet()){
            var f=level.getFluidState(e.getKey());int code=!f.is(FluidTags.WATER)?0:f.isSource()?8:f.isFalling()?9:f.getAmount();
            if(code!=e.getValue())return false;
        }
        return true;
    }

    void update(Minecraft mc) {
        tick++; require(tick<2400,"route probe timed out in phase "+phase+" label="+label+" marks="+marks.size());
        if(error!=null) throw new AssertionError("route fixture",error);
        var server=Objects.requireNonNull(mc.getSingleplayerServer());var id=mc.player.getUUID();
        if(tick==30) server.execute(()-> {
            try {
                var sp=server.getPlayerList().getPlayer(id); var level=sp.level();
                level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.WATER_SOURCE_CONVERSION,PARTITION,server);
                var o=new BlockPos(Integer.getInteger("sponge.fixtureX",-8),sp.blockPosition().getY()+24,Integer.getInteger("sponge.fixtureZ",0));
                for(int x=-HALF-1;x<=HALF+1;x++)for(int z=-HALF-1;z<=HALF+1;z++) {
                    var p=o.offset(x,0,z); boolean rim=Math.abs(x)==HALF+1||Math.abs(z)==HALF+1;
                    if(WATER_CLICK){
                        level.setBlock(p.below(2),Blocks.PRISMARINE_BRICKS.defaultBlockState(),2);
                        level.setBlock(p.below(),(rim?Blocks.DARK_PRISMARINE:Blocks.WATER).defaultBlockState(),2);
                    } else level.setBlock(p.below(),Blocks.PRISMARINE_BRICKS.defaultBlockState(),2);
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
            if(HALF>9) { SpongePlanner.SETTINGS.maxWaterBlocks=WaterSurvey.DEFAULT_MAX_WATER;mc.options.fov().set(100); }
            if(WATER_CLICK && tick<65){
                mc.player.setXRot(-90);
                if(tick<60)GameProbe.areaHintVisible=false;
                else require(!GameProbe.areaHintVisible,"survey prompt over sky");
                return;
            }
            aim(mc,Vec3.atCenterOf(origin));
            if(WATER_CLICK && tick>80)require(GameProbe.areaHintVisible,"missing survey prompt over water");
            if(tick>80 && mc.player.getMainHandItem().is(Items.SPONGE) && AreaPlanner.showSelectHint()) { click(SpongePlanner.areaKey); phase=1; changed=tick; }
        } else if(phase==1 && r!=null) {
            require(r.pocket().size()>=(2*HALF+1)*(2*HALF+1)-21,"big pool survey incomplete: "+r.pocket().size());
            var surveyData=AreaPlanner.surveyedData();
            long missingFloors=r.survey().water().stream().filter(w->{var c=surveyData.cells().get(w.below());return c==null||!c.known();}).count();
            System.out.printf("ROUTE SURVEY: %d cells, %d steps, %d unplanned, %d ticks, %d full surveys, missing floors %d, partial %b%n",r.pocket().size(),r.steps().size(),r.unplanned(),tick-changed,AreaPlanner.surveyCount(),missingFloors,r.partial());
            require(missingFloors==0,"visible prismarine floor was lost at grazing angles: "+missingFloors);
            if(PARTITION){
                require(r.partitionRequired()&&r.unplanned()>0&&r.refill(),"renewal-enabled large pool falsely promised complete drain: "+r.steps().size()+" steps, "+r.unplanned()+" unplanned");
                require(r.suggestion()!=null,"large source pool did not suggest a useful divider");
                require(r.steps().stream().allMatch(st->st.sources()>1||st.totalDry()>1),"route included zero-lasting-progress sponge");
                screenshot(mc,"partition-required");
                System.out.printf("ROUTE PARTITION: native renewal-on %d source pool, %d durable steps, %d still wet, divider %d blocks%n",r.pocket().size(),r.steps().size(),r.unplanned(),r.suggestion().blocks().size());
                partitionWall=r.suggestion();surveyCount=AreaPlanner.surveyCount();locked=r;
                mc.options.keyShift.setDown(true);phase=20;changed=tick;return;
            }
            if(WATER_CLICK){
                var site=r.steps().getFirst().spot();
                require(site.midair(),"expected water target");
                first=site.pos();locked=r;
                for(var side:net.minecraft.core.Direction.values())
                    require(mc.level.getBlockState(first.relative(side)).getShape(mc.level,first.relative(side)).isEmpty(),
                            "target has support "+first+" "+side);
                require(r.pocket().size()==50,"two-layer survey incomplete");
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(first.getX()+.5,first.getY()+2,first.getZ()+.5));
                phase=40;changed=tick;return;
            }
            require(r.steps().size()>=4,"route has fewer than four sites: "+r.steps().size());
            require(r.unplanned()==0,"renewal-off large route incomplete: "+r.unplanned());
            locked=r; surveyCount=AreaPlanner.surveyCount(); oldCount=r.steps().size(); first=r.steps().getFirst().spot().pos();
            expectedStates=r.steps().getFirst().expectedWater();waitTicks=Math.max(80,r.steps().getFirst().settleTicks()+60);
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+.5,origin.getY()+21,origin.getZ()+.5));
            phase=2;changed=tick;goodFrames=0;
        } else if(phase==40) {
            aim(mc,Vec3.atCenterOf(first));
            if(tick>changed+12 && AreaPlanner.aimingAtNext(mc,first)){
                SpongePlanner.SETTINGS.midairClick=false;
                require(WaterClick.target(mc,mc.hitResult)==mc.hitResult,"disabled click was redirected");
                SpongePlanner.SETTINGS.midairClick=true;
                click(mc.options.keyUse);phase=41;
            }
        } else if(phase==41) {
            if(tick%3==0) server.execute(()->placed=server.getPlayerList().getPlayer(id).level().getBlockState(first).is(Blocks.WET_SPONGE));
            if(placed && r!=null && r!=locked){
                require(r.steps().equals(locked.steps().subList(1,locked.steps().size())),"route did not advance");
                System.out.println("SPONGE WATER CLICK PASS");mc.stop();
            }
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
            if(placed && r!=null && r!=locked && AreaPlanner.surveyCount()==surveyCount && !r.steps().isEmpty()) {
                require(r.steps().equals(locked.steps().subList(1,locked.steps().size())),"planned click changed or reranked the remaining order");
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+.5,origin.getY()+21,origin.getZ()+.5));
                phase=7;changed=tick;goodFrames=0;
            }
        } else if(phase==7 && r!=null && !r.steps().isEmpty()) {
            aim(mc,Vec3.atCenterOf(origin));
            require(AreaPlanner.surveyCount()==surveyCount,"expected refill/decay triggered a survey");
            if(tick%5==0)server.execute(()->equilibriumMatched=matchesActual(server.getPlayerList().getPlayer(id).level(),expectedStates));
            if(tick>changed+waitTicks && equilibriumMatched && matches(r,true,70) && ++goodFrames>=6) {
                require(!marks.containsKey(first),"clicked sponge still marked");
                System.out.printf("ROUTE AFTER: real sponge placed; old first gone; %d new spots from %d initial; HUD %s%n",marks.size(),oldCount,label);
                screenshot(mc,"04-after-sponge");
                var next=r.steps().getFirst().spot();locked=r;first=next.pos();placed=false;
                expectedStates=r.steps().getFirst().expectedWater();waitTicks=Math.max(80,r.steps().getFirst().settleTicks()+60);equilibriumMatched=false;
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(next.pos().getX()+.5,next.pos().getY()+2,next.pos().getZ()+.5));
                phase=8;changed=tick;
            }
        } else if(phase==8 && r==locked) {
            aim(mc,r.steps().getFirst().spot().hit());
            if(tick>changed+8&&AreaPlanner.aimingAtNext(mc,first)){click(mc.options.keyUse);phase=9;changed=tick;}
        } else if(phase==9) {
            require(AreaPlanner.surveyCount()==surveyCount,"second expected placement triggered a survey");
            if(r!=null&&r!=locked) {
                require(r.steps().equals(locked.steps().subList(1,locked.steps().size())),"second expected placement unnecessarily replanned");
                locked=r;phase=10;changed=tick;
            }
        } else if(phase==10) {
            require(r==locked&&AreaPlanner.surveyCount()==surveyCount,"ordinary post-placement water ticks changed the route");
            if(tick%5==0)server.execute(()->equilibriumMatched=matchesActual(server.getPlayerList().getPlayer(id).level(),expectedStates));
            if(tick>changed+waitTicks&&equilibriumMatched) {
                // A genuinely unexpected new solid inside the pinned body invalidates once.
                var p=r.pocket().stream().filter(w->!w.equals(first)&&!w.equals(r.steps().getFirst().spot().pos())).min(Comparator.comparingDouble(origin::distSqr)).orElseThrow();
                server.execute(()->{var sp=server.getPlayerList().getPlayer(id);sp.teleportTo(p.getX()+.5,p.getY()+12,p.getZ()+.5);sp.level().setBlockAndUpdate(p,Blocks.STONE.defaultBlockState());});
                phase=11;changed=tick;
            }
        } else if(phase==11) {
            require(r!=null,"refresh blanked live route");
            require(AreaPlanner.surveyCount()<=surveyCount+1,"unexpected edit repeatedly restarted surveying");
            if(AreaPlanner.surveyCount()==surveyCount+1&&!AreaPlanner.refreshing()&&r!=locked&&tick>changed+40) {
                System.out.println("ROUTE EDIT: exactly one rescan for an unexpected solid block; stable HUD");
                screenshot(mc,"05-unexpected-block-refresh");
                locked=r;surveyCount=AreaPlanner.surveyCount();
                first=r.pocket().stream().filter(w->!w.equals(r.steps().isEmpty()?origin:r.steps().getFirst().spot().pos())&&mc.level.getBlockState(w).is(Blocks.WATER))
                        .min(Comparator.comparingDouble(origin::distSqr)).orElseThrow();
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(first.getX()+.5,first.getY()+2,first.getZ()+.5));
                phase=12;changed=tick;
            }
        } else if(phase==20&&mc.player.isShiftKeyDown()&&tick>changed+2){
            click(SpongePlanner.areaKey);phase=21;changed=tick;
        } else if(phase==21&&tick>changed+1){
            mc.options.keyShift.setDown(false);
            require(AreaPlanner.hasDivider(),"divider shortcut failed");
            if(r==null||r.modeled()==null||AreaPlanner.refreshing())return;
            require(AreaPlanner.surveyCount()==surveyCount,"virtual divider started another survey");
            require(r.pocket().size()<locked.pocket().size()&&r.pocket().size()>64,"divider did not partition the large water body");
            require(partitionWall.blocks().stream().allMatch(pos->mc.level.getFluidState(pos).is(FluidTags.WATER)),"preview changed the real water");
            partitionNear=Set.copyOf(r.pocket());locked=r;screenshot(mc,"partition-virtual");
            // Test fixture only: construct the displayed large divider using actual
            // server block writes, then ensure the pinned client selects its side.
            server.execute(()->{var sp=server.getPlayerList().getPlayer(id);for(var pos:partitionWall.blocks())sp.level().setBlockAndUpdate(pos,Blocks.DARK_PRISMARINE.defaultBlockState());});
            phase=22;changed=tick;
        } else if(phase==22){
            require(r!=null,"real divider blanked the existing route");
            require(AreaPlanner.surveyCount()<=surveyCount+1,"real divider caused repeated surveys");
            if(AreaPlanner.surveyCount()==surveyCount+1&&!AreaPlanner.refreshing()&&r.modeled()==null&&r!=locked){
                require(r.pocket().equals(partitionNear),"actual solid partition differs from the simulated side: "+r.pocket().size()+"/"+partitionNear.size());
                require(partitionWall.blocks().stream().allMatch(pos->mc.level.getBlockState(pos).is(Blocks.DARK_PRISMARINE)),"actual divider not complete");
                screenshot(mc,"partition-real");
                System.out.printf("SPONGE PROBE PASS: renewable large reservoir, virtual %d-block divider, actual built divider retains %d-cell selected side, one resurvey%n",partitionWall.blocks().size(),r.pocket().size());
                mc.stop();phase=23;
            }
        } else if(phase==12) {
            aim(mc,Vec3.atCenterOf(first.below()).add(0,.499,0));
            if(tick>changed+8&&AreaPlanner.aimingAtNext(mc,first)){click(mc.options.keyUse);phase=13;changed=tick;}
        } else if(phase==13) {
            require(r!=null,"wrong placement blanked route");
            require(AreaPlanner.surveyCount()<=surveyCount+1,"wrong sponge repeatedly resurveyed");
            if(AreaPlanner.surveyCount()==surveyCount+1&&!AreaPlanner.refreshing()&&r!=locked&&tick>changed+40) {
                System.out.println("SPONGE PROBE PASS: two manual planned sponge placements, preserved order through water ticks, one resurvey each for unexpected block and wrong sponge, stable HUD");
                screenshot(mc,"06-wrong-sponge-refresh");mc.stop();phase=14;
            }
        }
    }
}
