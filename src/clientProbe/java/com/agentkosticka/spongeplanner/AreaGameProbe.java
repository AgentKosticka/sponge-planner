package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** Runs the user's area controls in a fresh local world. Only the probe builds fixtures and presses keys. */
final class AreaGameProbe {
    private int tick, phase, changed, stable;
    private Set<BlockPos> refillEdges;
    private long placedAt;
    private volatile boolean flowed;
    private int requested;
    private volatile BlockPos origin;
    private volatile Throwable error;
    private volatile boolean manual, wallAcknowledged;
    private DrainRoute.Divider expected;
    private DrainRoute.Spot target;
    private int expectedCount, stableSurveys;
    private DrainRoute.Result pinnedResult;
    private volatile boolean unrelatedChanged;
    private boolean atOverlook, checkedHide, checkedSettings;
    private BlockPos markBase;
    private BlockPos wallPos;

    private static void require(boolean value,String msg) { if (!value) throw new AssertionError(msg); }

    void update(Minecraft mc) {
        tick++;
        require(tick<900,"area input sequence stalled in phase "+phase);
        if (error != null) throw new AssertionError("area fixture failed",error);
        var server = Objects.requireNonNull(mc.getSingleplayerServer());
        var id = mc.player.getUUID();
        if (tick == 30) server.execute(() -> {
            try {
                var sp=server.getPlayerList().getPlayer(id); var level=sp.level();
                var o=new BlockPos(Integer.getInteger("sponge.fixtureX",-8),sp.blockPosition().getY()+24,Integer.getInteger("sponge.fixtureZ",0));
                validateRoute(level,o.above(18));
                validateSplit(level,o.above(30));
                createRefillFixture(level,o.north(12).above(9));
                for (int x=-4;x<=15;x++) for (int z=-4;z<=4;z++) {
                    var p=o.offset(x,0,z);
                    boolean room=x>=-3 && x<=3 && z>=-3 && z<=3;
                    boolean sea=x>=5 && x<=14 && z>=-3 && z<=3;
                    boolean intake=x==4 && z==0;
                    level.setBlock(p.below(),Blocks.PRISMARINE_BRICKS.defaultBlockState(),2);
                    level.setBlock(p,(room || sea || intake ? Blocks.WATER : Blocks.DARK_PRISMARINE).defaultBlockState(),2);
                }
                level.setBlock(o.west(4),Blocks.REDSTONE_LAMP.defaultBlockState(),2);
                // Visible waterlogged block: absorbs water, retains its solid after drainage.
                level.setBlock(o.north(2).west(2),Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true),2);
                sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,4));
                sp.getInventory().setItem(1,new ItemStack(Items.PRISMARINE,16));
                sp.inventoryMenu.broadcastChanges();
                sp.getAbilities().flying=true; sp.onUpdateAbilities();
                sp.teleportTo(o.getX()-1.6,o.getY()+7,o.getZ()+.5);
                origin=o;
            } catch (Throwable t) { error=t; }
        });
        if (origin != null && !flowed && tick>85 && (tick-requested)>9) {
            requested=tick;
            server.execute(()->{
                try {
                    var lev=server.getPlayerList().getPlayer(id).level();
                    if (lev.getGameTime()-placedAt<35) return;
                    long wetAgain=refillEdges.stream().filter(p->lev.getFluidState(p).is(FluidTags.WATER)).count();
                    require(wetAgain>0,"no flagged feeder edge actually refilled after the vanilla ticks");
                    System.out.printf("AREA REFILL: %d / %d flagged edges are already wet after %d real fluid ticks%n",
                            wetAgain,refillEdges.size(),lev.getGameTime()-placedAt);
                    flowed=true;
                } catch (Throwable t) { error=t; }
            });
        }
        if (origin == null || mc.player.distanceToSqr(Vec3.atCenterOf(origin))>22*22) return;
        var r=AreaPlanner.result();
        if (tick % 60 == 0) System.out.printf("AREA phase=%d t=%d selected=%b pocket=%s open=%s suggestion=%s moves=%s%n",phase,tick,AreaPlanner.selected(),
                r==null?"-":r.pocket().size(),r==null?"-":r.open(),r==null?"-":r.suggestion(),r==null?"-":r.steps().size());
        if (phase==4 && tick>changed+5 && mc.player.getMainHandItem().is(Items.PRISMARINE) && tick%8==0)
            click(mc.options.keyHotbarSlots[0]);
        // A newly joined creative client can send an old on-ground ability state after the
        // server has teleported it. Keep this test player (not the mod) in flight, then
        // verify the actual camera perch before observing the long-range hint.
        if (mc.player.getAbilities().mayfly && !mc.player.getAbilities().flying) {
            mc.player.getAbilities().flying=true; mc.player.onUpdateAbilities();
        }
        if (phase==0 && Math.abs(mc.player.getY()-(origin.getY()+7))>.2) {
            if (tick%12==0) server.execute(()->server.getPlayerList().getPlayer(id)
                    .teleportTo(origin.getX()-1.6,origin.getY()+7,origin.getZ()+.5));
            return;
        }
        if (phase<=3) aim(mc,Vec3.atCenterOf(origin));
        if (phase==1 && AreaPlanner.selected() && !atOverlook) {
            atOverlook=true;
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()-1.6,origin.getY()+3,origin.getZ()+.5));
        }
        if (phase==0 && tick>46 && mc.player.getMainHandItem().is(Items.SPONGE)) {
            if (!GameProbe.areaHintVisible || !AreaPlanner.showSelectHint()) return;
            require(SpongePlanner.current()==null && !mc.player.isWithinBlockInteractionRange(origin,0),
                    "hint fixture was already in ordinary placement range");
            var mapping=SpongePlanner.areaKey;
            var original=InputConstants.getKey(mapping.saveString());
            mapping.setKey(InputConstants.getKey(mc.options.keyInventory.saveString()));
            require(!SpongePlanner.usableKey(mc,mapping),"shared key considered usable");
            mapping.setKey(InputConstants.UNKNOWN);
            require(!SpongePlanner.usableKey(mc,mapping),"unbound key considered usable");
            mapping.setKey(original); KeyMapping.resetMapping();
            System.out.println("AREA DISCOVERY: visible J hint outside placement range, unbound/conflicting bindings rejected");
            click(SpongePlanner.areaKey); phase=1; changed=tick;
        } else if (phase==1 && r!=null && r.suggestion()!=null && tick>changed+7) {
            if (!mc.levelRenderer.isSectionCompiledAndVisible(origin,800)
                    || !mc.levelRenderer.isSectionCompiledAndVisible(origin.east(8),800)) return;
            if (++stable < 30) return; stable=0;
            require(r.pocket().size()>49 && r.open(),"looked at connected sea but didn't label the survey's open limit");
            require(r.steps().size()>1 && r.refill(),"expected a provisional multi-step plan");
            expected=r.suggestion(); require(expected.blocks().size()<=2,"suggestion missed the narrow intake: "+expected);
            System.out.printf("AREA LIVE: %d visible, %d before-refill steps, divider %s%n",r.pocket().size(),r.steps().size(),expected.blocks());
            screenshot(mc,"01-water-area");
            // Look at another body and move beyond the original camera's eight-block region.
            // No state in the selected room changes; neither its snapshot nor route may run again.
            pinnedResult=r; stableSurveys=AreaPlanner.surveyCount(); require(stableSurveys==1,"initial body was surveyed more than once"); phase=11; changed=tick;
            server.execute(()-> {
                var sp=server.getPlayerList().getPlayer(id); var other=origin.north(12).above(9);
                sp.level().setBlockAndUpdate(other.east(8),Blocks.PRISMARINE.defaultBlockState());
                sp.teleportTo(other.getX()+.5,other.getY()+3,other.getZ()+.5); unrelatedChanged=true;
            });
        } else if (phase==11) {
            aim(mc,Vec3.atCenterOf(origin.north(12).above(9)));
            require(r==pinnedResult && AreaPlanner.surveyCount()==stableSurveys,"moving or looking at another body replaced/re-surveyed the pinned result");
            if(unrelatedChanged && tick>changed+45) {
                require(mc.player.getZ()<origin.getZ()-8,"test camera never reached the disconnected reservoir");
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()-1.6,origin.getY()+3,origin.getZ()+.5));
                phase=12; changed=tick;
            }
        } else if (phase==12) {
            aim(mc,Vec3.atCenterOf(origin));
            require(r==pinnedResult && AreaPlanner.surveyCount()==stableSurveys,"returning to the area changed an unchanged survey");
            if(tick==changed+6 || tick==changed+14) {
                boolean lit=tick==changed+6;
                server.execute(()->server.getPlayerList().getPlayer(id).level().setBlockAndUpdate(origin.west(4),
                        Blocks.REDSTONE_LAMP.defaultBlockState().setValue(BlockStateProperties.LIT,lit)));
            }
            if(tick>changed+25) {
                System.out.println("AREA PINNED: same immutable result and one survey after walking, turning away, unrelated update, lamp toggles and returning");
                mc.options.keyShift.setDown(true); phase=2; changed=tick;
            }
        } else if (phase==2 && mc.player.isShiftKeyDown() && tick>changed+2) {
            click(SpongePlanner.areaKey); phase=3; changed=tick;
        } else if (phase==3 && tick>changed+1) {
            mc.options.keyShift.setDown(false);
            if (!AreaPlanner.hasDivider()) throw new AssertionError("Sneak + area key lost its visible divider");
            if (r==null || r.modeled()==null) return;
            if(!SpongePlanner.text(RouteDisplay.countKey(r,AreaPlanner.remembered()),r.steps().size()).getString().equals(GameProbe.areaSpongeLabel)) return;
            require(AreaPlanner.surveyCount()==stableSurveys,"virtual divider or a display setting restarted the actual survey");
            if (!checkedSettings) {
                var menu=(me.shedaniel.clothconfig2.gui.AbstractConfigScreen)new Menu().getModConfigScreenFactory().create(new net.minecraft.client.gui.screens.PauseScreen(true));
                mc.gui.setScreen(menu);
                var opacity=(me.shedaniel.clothconfig2.gui.entries.IntegerSliderEntry)menu.getCategorizedEntries()
                        .get(SpongePlanner.text("overlay")).stream().filter(e->e.getFieldName().equals(SpongePlanner.text("opacity")))
                        .findFirst().orElseThrow();
                opacity.setValue(70); menu.saveAll(true); mc.gui.setScreen(null); checkedSettings=true;
                require(AreaPlanner.selected() && AreaPlanner.hasDivider() && SpongePlanner.SETTINGS.opacity==70,
                        "changing display opacity erased the selected room or its divider");
                System.out.println("AREA SETTINGS: real Cloth opacity change retained the selected room and divider");
                return;
            }
            if (++stable<12) return; stable=0;
            require(!r.open() && r.pocket().size()>=40 && r.pocket().size()<=51,"divider selected wrong side: "+r.pocket().size());
            require(r.steps().size()==1 && r.unplanned()==0,"no single-placement plan for the small room: "+r.steps());
            require(expected.blocks().stream().allMatch(p->mc.level.getFluidState(p).is(FluidTags.WATER)),"preview placed a wall");
            screenshot(mc,"02-divider-preview"); phase=31; changed=tick;
            System.out.printf("AREA DIVIDER: %d wall blocks, %d water, %d placements%n",r.modeled().blocks().size(),r.pocket().size(),r.steps().size());
            require(r.modeled().blocks().size()==1,"unexpected divider material requirement");
            wallPos=r.modeled().blocks().iterator().next();
            click(mc.options.keyHotbarSlots[1]);
            // Move to the intake as a player would when switching from planning to construction.
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(wallPos.getX()+.5,wallPos.getY()+2,wallPos.getZ()+.5));
        } else if (phase==31 && mc.player.getMainHandItem().is(Items.PRISMARINE) && AreaPlanner.construction()!=null) {
            var guide=AreaPlanner.construction(); require(guide.unfinished().contains(wallPos),"building-block guide lost its marker");
            if (!checkedHide) { mc.gui.hud.toggle(); phase=311; changed=tick; return; }
            aim(mc,Vec3.atCenterOf(wallPos.below()).add(0,.499,0));
            if (tick>changed+9 && mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult h
                    && h.getBlockPos().equals(wallPos.below()) && h.getDirection()==net.minecraft.core.Direction.UP) {
                screenshot(mc,"03-build-divider");
                click(mc.options.keyUse); phase=32; changed=tick;
            }
        } else if (phase==311 && tick>changed+4) {
            require(mc.gui.hud.isHidden() && AreaPlanner.selected() && AreaPlanner.result()==null
                    && AreaPlanner.construction()==null && SpongePlanner.current()==null,"F1 kept an invisible forecast");
            mc.gui.hud.toggle(); checkedHide=true; phase=31; changed=tick;
            System.out.println("AREA F1: hidden HUD paused the guide and computation without clearing the selection");
        } else if (phase==32 && !wallAcknowledged) {
            // Client placement is predicted. Moving the test player before the server sees
            // use can make it reject a click that was actually in reach at the time.
            if (tick%3==0) server.execute(()->wallAcknowledged=server.getPlayerList().getPlayer(id).level()
                    .getBlockState(wallPos).is(Blocks.PRISMARINE));
            if (tick>changed+24 && !mc.level.getBlockState(wallPos).is(Blocks.PRISMARINE)) {
                phase=31; changed=tick;
            }
        } else if (phase==32 && wallAcknowledged && mc.level.getBlockState(wallPos).is(Blocks.PRISMARINE)
                && AreaPlanner.construction()!=null && AreaPlanner.construction().unfinished().isEmpty()) {
            require(AreaPlanner.construction().unseen()==0,"wall completion not visible");
            System.out.println("AREA MANUAL WALL: actual building block + use input, guide remained visible, 1 -> 0 blocks needed");
            // Return to the overlook where all 49 near cells are visible before comparing the drain.
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()-1.6,origin.getY()+3,origin.getZ()+.5));
            click(mc.options.keyHotbarSlots[0]); phase=4; changed=tick;
        } else if (phase==4 && r!=null && r.modeled()==null && !r.open() && !r.steps().isEmpty() && tick>changed+5) {
            require(r.survey().water().stream().noneMatch(p->p.getX()>origin.getX()+5),"plan crossed the wall");
            var first=r.steps().getFirst(); target=first.spot(); expectedCount=first.removed();
            if(expectedCount!=49 || r.pocket().size()!=49 || r.steps().size()!=1) {
                if(tick>changed+50) {
                    var all=DrainRoute.plan(r.survey(),r.survey().water().stream().map(p->new DrainRoute.Spot(p,p.below(),true)).toList(),Map.of(),null);
                    throw new AssertionError("closed room, real eye "+mc.player.getEyePosition()+" vs origin "+origin
                            +", visible="+r.pocket().size()+", verified route="+r.steps().stream().map(st->st.spot().pos()+":"+st.removed()+"/"+st.drain().sheltered()).toList()
                            +", all wet positions (ignores support)="+all.steps().stream().map(st->st.spot().pos()+":"+st.removed()).toList());
                }
                return;
            }
            if (!target.inReach()) {
                var p=target.pos();
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(p.getX()+.5,p.getY()+2.1,p.getZ()+.5));
            }
            phase=5; changed=tick;
        } else if (phase==5 && r!=null && !r.steps().isEmpty()) {
            var next=r.steps().getFirst(); target=next.spot(); expectedCount=next.removed();
            aim(mc,target.hit());
            if (tick>changed+3 && AreaPlanner.aimingAtNext(mc,target.pos())) {
                require(mc.level.getFluidState(origin.east(8)).is(FluidTags.WATER),"far side changed before the click");
                System.out.printf("AREA CLICK: %s support %s, inReach=%s, predicted=%d, visible=%d, partial=%s%n",
                        target.pos(),target.support(),target.inReach(),expectedCount,r.pocket().size(),r.partial());
                click(mc.options.keyUse); phase=6; changed=tick;
            }
        } else if (phase==6 && !manual && tick>changed+3 && mc.level.getBlockState(target.pos()).is(Blocks.WET_SPONGE)) {
            server.execute(()->{
                try {
                    var lev=server.getPlayerList().getPlayer(id).level();
                    if (!lev.getBlockState(target.pos()).is(Blocks.WET_SPONGE)) return;
                    require(lev.getFluidState(origin.east(8)).is(FluidTags.WATER),"unselected far room was drained");
                    require(lev.getBlockState(origin.north(2).west(2)).is(Blocks.OAK_SLAB)
                            && lev.getFluidState(origin.north(2).west(2)).isEmpty(),"waterlogged slab lost or still wet");
                    int stillWet=0; for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)
                        if(lev.getFluidState(origin.offset(x,0,z)).is(FluidTags.WATER))stillWet++;
                    require(stillWet==0,"recommended sponge left "+stillWet+" water blocks; predicted "+expectedCount);
                    manual=true;
                } catch(Throwable t) { error=t; }
            });
        } else if (phase==6 && manual && r!=null && r.pocket().isEmpty()) {
            if(!SpongePlanner.text(RouteDisplay.countKey(r,AreaPlanner.remembered()),0).getString().equals(GameProbe.areaSpongeLabel)) return;
            System.out.println("AREA SPONGES: actual visible count reached zero after manual placement");
            System.out.printf("AREA MANUAL: real use drained room (%d predicted), far room preserved, plan refreshed to zero%n",expectedCount);
            click(SpongePlanner.areaKey); phase=7; changed=tick;
        } else if (phase==7 && !AreaPlanner.selected() && flowed) {
            require(!AreaPlanner.hasDivider(),"clear left a virtual wall");
            // Clear and deliberately select the still-wet far room.
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+9.5,origin.getY()+5,origin.getZ()+.5));
            phase=71; changed=tick;
        } else if (phase==71 && tick>changed+12) {
            aim(mc,Vec3.atCenterOf(origin.east(9)));
            if(tick>changed+16) { click(SpongePlanner.areaKey); phase=72; changed=tick; }
        } else if(phase==72 && AreaPlanner.selected() && r!=null && !r.pocket().isEmpty()) {
            require(r.pocket().stream().allMatch(p->p.getX()>origin.getX()+4),"explicit new selection wandered into the drained near room");
            require(AreaPlanner.surveyCount()==1,"new selection was surveyed more than once");
            System.out.printf("AREA SWITCH: explicit far-room selection, %d wet cells, one survey%n",r.pocket().size());
            click(SpongePlanner.areaKey); phase=73; changed=tick;
        } else if(phase==73 && !AreaPlanner.selected()) {
            markBase=origin.above(10);
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(markBase.getX()+.5,markBase.getY(),markBase.getZ()+.5));
            phase=8; changed=tick;
        } else if ((phase==8 || phase==9) && tick>changed+5) {
            var front=markBase.east(4).above(); var behind=markBase.west().above();
            aim(mc,Vec3.atCenterOf(front));
            if(tick>changed+10 && phase==8) {
                var backFar=markBase.west(8).above(); var frontFar=markBase.east(8).above();
                require(AreaOverlay.navigation(mc,new DrainRoute.Spot(backFar,backFar.below(),false)).equals("area.turn"),
                        "unreachable target behind player only told them to walk closer");
                require(AreaOverlay.navigation(mc,new DrainRoute.Spot(frontFar,frontFar.below(),false)).equals("area.move"),
                        "no move-closer instruction after facing the unreachable target");
                require(front.equals(AreaOverlay.visibleWallMark(mc,List.of(behind,front))),"near offscreen wall swallowed farther visible mark");
                require(AreaOverlay.visibleRoutePoint(mc,front)!=null && AreaOverlay.visibleRoutePoint(mc,behind)==null,"route badge ignored current field of view");
                server.execute(()->server.getPlayerList().getPlayer(id).level().setBlockAndUpdate(markBase.east(2).above(),Blocks.STONE.defaultBlockState()));
                phase=9; changed=tick;
            } else if(phase==9 && mc.level.getBlockState(markBase.east(2).above()).is(Blocks.STONE)) {
                require(AreaOverlay.visibleWallMark(mc,List.of(behind,front))==null,"reticle drew through solid obstruction");
                require(AreaOverlay.visibleRoutePoint(mc,front)==null,"route number showed through an opaque block");
                System.out.println("AREA RETICLE: nearer offscreen cell skipped, solid occluder hides the farther mark");
                System.out.println("SPONGE PROBE PASS: area detection, planned inlet wall, manual real sponge, progress and clear");
                phase=10; mc.stop();
            }
        }
        require(tick<720,"area probe timed out in phase "+phase+" with "+(r==null?"no plan":"pocket="+r.pocket().size()+", steps="+r.steps().size()+", open="+r.open()+", divider="+r.suggestion()));
    }

    private static void screenshot(Minecraft mc,String name) {
        Screenshot.grab(mc.gameDirectory,name+".png",mc.gameRenderer.mainRenderTarget(),1,msg->{});
    }

    private void createRefillFixture(ServerLevel level,BlockPos o) {
        // A broad walled reservoir leaves neighboring sources after the first real sponge.
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) {
            var p=o.offset(x,0,z); level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            boolean rim=Math.abs(x)==7 || Math.abs(z)==7;
            level.setBlock(p,(rim?Blocks.STONE:Blocks.WATER).defaultBlockState(),2);
        }
        var snap=new WaterSurvey(o,16,WaterSurvey.CAP,List.of(o),p->VisibleWater.classify(level.getBlockState(p)));
        while(snap.result()==null) snap.advance(128);
        var plan=DrainRoute.plan(snap.result(),List.of(new DrainRoute.Spot(o,o.below(),true)),Map.of(),null);
        require(plan.refill(),"open sources not flagged before placement");
        refillEdges=plan.steps().getFirst().drain().edges(); require(!refillEdges.isEmpty(),"no actual known refill edge");
        level.setBlockAndUpdate(o,Blocks.SPONGE.defaultBlockState());
        require(refillEdges.stream().noneMatch(p->level.getFluidState(p).is(FluidTags.WATER)),"flagged edge not initially dry");
        placedAt=level.getGameTime();
    }

    private static void click(KeyMapping key) { KeyMapping.click(InputConstants.getKey(key.saveString())); }
    private static void aim(Minecraft mc,Vec3 to) {
        Vec3 a=to.subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-a.x,a.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(a.y,Math.hypot(a.x,a.z))));
    }

    static void validateSplit(ServerLevel level,BlockPos o) {
        var channel=new ArrayList<BlockPos>();
        for(int x=-14;x<=14;x++) {
            var p=o.east(x); level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(p.north(),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(p.south(),Blocks.STONE.defaultBlockState(),2);
            boolean end=Math.abs(x)==14;
            level.setBlock(p,(end?Blocks.STONE:Blocks.WATER).defaultBlockState(),2);
            if(!end) channel.add(p);
        }
        var previous=new LinkedHashSet<>(channel); int rounds=0;
        level.setBlockAndUpdate(o,Blocks.SPONGE.defaultBlockState());
        for(;rounds<6;rounds++) {
            var seeds=new ArrayList<>(previous); seeds.sort(Comparator.comparingDouble(o::distSqr));
            var scan=new WaterSurvey(o,16,WaterSurvey.CAP,seeds,p->VisibleWater.classify(level.getBlockState(p)),
                    p->level.getBlockState(p).isAir() || level.getBlockState(p).is(Blocks.WET_SPONGE));
            while(scan.result()==null)scan.advance(7);
            var expected=new HashSet<BlockPos>();
            for(var p:channel)if(level.getFluidState(p).is(FluidTags.WATER))expected.add(p);
            require(expected.equals(scan.result().water()),"lost a residual pool after physical placement "+rounds);
            if(expected.isEmpty()) break;
            var spots=expected.stream().map(p->new DrainRoute.Spot(p,p.below(),true)).toList();
            var plan=DrainRoute.plan(scan.result(),spots,Map.of(),null);
            if(rounds==0) require(plan.pockets()==2,"first real sponge did not expose split-pocket fixture");
            require(!plan.steps().isEmpty(),"no route through residual water");
            previous.clear(); previous.add(o); previous.addAll(scan.result().bridges()); previous.addAll(plan.pocket());
            level.setBlockAndUpdate(plan.steps().getFirst().spot().pos(),Blocks.SPONGE.defaultBlockState());
        }
        require(rounds>=2 && rounds<6,"failed to finish both residual pools");
        System.out.printf("AREA VANILLA SPLIT: both physical residual pools tracked until dry across %d more sponges%n",rounds);
    }

    static void validateRoute(ServerLevel level,BlockPos o) {
        var pool=new LinkedHashSet<BlockPos>();
        for(int x=-10;x<=10;x++) for(int z=0;z<3;z++) {
            var p=o.offset(x,0,z); pool.add(p);
            level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2); level.setBlock(p,Blocks.WATER.defaultBlockState(),2);
        }
        var scan=new WaterSurvey(o,16,WaterSurvey.CAP,List.of(o),p->VisibleWater.classify(level.getBlockState(p)));
        while(scan.result()==null) scan.advance(128);
        var spots=pool.stream().map(p->new DrainRoute.Spot(p,p.below(),true)).toList();
        var r=DrainRoute.plan(scan.result(),spots,Map.of(),null);
        require(r.steps().size()>=2 && r.unplanned()==0 && r.refill(),"bad multi-step channel plan");
        int total=0;
        for(var step:r.steps()) {
            var wet=new HashSet<BlockPos>();
            for(var p:pool) if(level.getFluidState(p).is(FluidTags.WATER)) wet.add(p);
            level.setBlockAndUpdate(step.spot().pos(),Blocks.SPONGE.defaultBlockState());
            wet.removeIf(p->level.getFluidState(p).is(FluidTags.WATER));
            var expected=new HashSet<>(step.drain().absorbed());
            if (wet.contains(step.spot().pos())) expected.add(step.spot().pos());
            require(expected.equals(wet),"pre-refill placement differs from vanilla");
            total+=wet.size();
        }
        require(total==pool.size(),"route left water in the channel");
        System.out.printf("AREA VANILLA ROUTE: %d immediate placements matched %d blocks exactly%n",r.steps().size(),total);
    }
}
