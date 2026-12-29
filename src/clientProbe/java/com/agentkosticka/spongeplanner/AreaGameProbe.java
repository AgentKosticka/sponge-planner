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
    private volatile boolean manual;
    private DrainRoute.Divider expected;
    private DrainRoute.Spot target;
    private int expectedCount;
    private BlockPos wallPos;

    private static void require(boolean value,String msg) { if (!value) throw new AssertionError(msg); }

    void update(Minecraft mc) {
        tick++;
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
                // Visible waterlogged block: absorbs water, retains its solid after drainage.
                level.setBlock(o.north(2).west(2),Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true),2);
                sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,4));
                sp.getInventory().setItem(1,new ItemStack(Items.PRISMARINE,16));
                sp.inventoryMenu.broadcastChanges();
                sp.getAbilities().flying=true; sp.onUpdateAbilities();
                sp.teleportTo(o.getX()-1.6,o.getY()+3,o.getZ()+.5);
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
        if (phase<=3) aim(mc,Vec3.atCenterOf(origin));
        if (phase==0 && tick>46 && mc.player.getMainHandItem().is(Items.SPONGE)) {
            click(SpongePlanner.areaKey); phase=1; changed=tick;
        } else if (phase==1 && r!=null && r.suggestion()!=null && tick>changed+7) {
            if (!mc.levelRenderer.isSectionCompiledAndVisible(origin,800)
                    || !mc.levelRenderer.isSectionCompiledAndVisible(origin.east(8),800)) return;
            if (++stable < 30) return; stable=0;
            require(r.pocket().size()>49 && r.open(),"looked at connected sea but didn't label the survey's open limit");
            require(r.steps().size()>1 && r.refill(),"expected a provisional multi-step plan");
            expected=r.suggestion(); require(expected.blocks().size()<=2,"suggestion missed the narrow intake: "+expected);
            System.out.printf("AREA LIVE: %d visible, %d before-refill steps, divider %s%n",r.pocket().size(),r.steps().size(),expected.blocks());
            screenshot(mc,"01-water-area"); mc.options.keyShift.setDown(true); phase=2; changed=tick;
        } else if (phase==2 && mc.player.isShiftKeyDown() && tick>changed+2) {
            click(SpongePlanner.areaKey); phase=3; changed=tick;
        } else if (phase==3 && tick>changed+1) {
            mc.options.keyShift.setDown(false);
            if (!AreaPlanner.hasDivider()) throw new AssertionError("Sneak + area key lost its visible divider");
            if (r==null || r.modeled()==null) return;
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
            aim(mc,Vec3.atCenterOf(wallPos.below()).add(0,.499,0));
            if (tick>changed+9 && mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult h
                    && h.getBlockPos().equals(wallPos.below()) && h.getDirection()==net.minecraft.core.Direction.UP) {
                screenshot(mc,"03-build-divider");
                click(mc.options.keyUse); phase=32; changed=tick;
            }
        } else if (phase==32 && mc.level.getBlockState(wallPos).is(Blocks.PRISMARINE)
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
            System.out.printf("AREA MANUAL: real use drained room (%d predicted), far room preserved, plan refreshed to zero%n",expectedCount);
            click(SpongePlanner.areaKey); phase=7; changed=tick;
        } else if (phase==7 && !AreaPlanner.selected() && flowed) {
            require(!AreaPlanner.hasDivider(),"clear left a virtual wall");
            System.out.println("SPONGE PROBE PASS: area detection, planned inlet wall, manual real sponge, progress and clear");
            phase=8; mc.stop();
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
