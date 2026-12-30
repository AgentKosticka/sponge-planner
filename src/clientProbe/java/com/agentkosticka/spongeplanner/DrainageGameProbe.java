package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import java.util.*;

/** Test-only server fixtures with real vanilla fluid ticks, plus real client aiming and use. */
public final class DrainageGameProbe {
    private static final boolean ENABLED=Boolean.getBoolean("sponge.drainageProbe");
    private static final ArrayList<Vec3> badgeCenters=new ArrayList<>();
    public static void badge(float x,float y) { if(ENABLED&&badgeCenters.size()<3000)badgeCenters.add(new Vec3(x,y,0)); }
    private int tick,phase,changed,surveys;
    private volatile int serverPhase;
    private long due;
    private volatile Throwable error;
    private volatile BlockPos base,source,target;
    private BlockPos renewOrigin,renewTarget,channel;
    private volatile int waterfallWater,waterfallSources;
    private volatile boolean clicked,settled;
    private DrainRoute.Result pinned;
    private static void require(boolean ok,String msg) { if(!ok)throw new AssertionError(msg); }
    private static void click(KeyMapping key) { KeyMapping.click(InputConstants.getKey(key.saveString())); }
    private static void aim(Minecraft mc,Vec3 p) {
        var a=p.subtract(mc.player.getEyePosition());mc.player.setYRot((float)Math.toDegrees(Math.atan2(-a.x,a.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(a.y,Math.hypot(a.x,a.z))));
    }
    private static void screenshot(Minecraft mc,String name) { Screenshot.grab(mc.gameDirectory,name+".png",mc.gameRenderer.mainRenderTarget(),1,msg->{}); }
    private record Survey(WaterSurvey.MapView map,Drainage.Data data) {}
    private static boolean wet(ServerLevel l,BlockPos p) {return l.getFluidState(p).is(FluidTags.WATER);}
    private static Drainage.Cell info(ServerLevel l,BlockPos p) {
        var state=l.getBlockState(p);var f=state.getFluidState();boolean water=f.is(FluidTags.WATER);
        var shape=state.getCollisionShape(l,p);int faces=0;
        for(var d:Direction.values())if(!Shapes.mergedFaceOccludes(shape,Shapes.empty(),d))faces|=1<<d.ordinal();
        return new Drainage.Cell(water&&f.isSource(),water&&f.isFalling(),water?f.getAmount():0,state.isSolid(),faces);
    }
    private static Survey survey(ServerLevel l,Set<BlockPos> water,boolean renewal) {
        var cells=new HashMap<BlockPos,SpongeSearch.Cell>();var data=new HashMap<BlockPos,Drainage.Cell>();
        for(var p:water) {
            cells.put(p,VisibleWater.classify(l.getBlockState(p)));data.put(p,info(l,p));
            for(var side:Direction.values()) {var n=p.relative(side);cells.putIfAbsent(n,VisibleWater.classify(l.getBlockState(n)));data.putIfAbsent(n,info(l,n));}
        }
        var map=new WaterSurvey.MapView(water.iterator().next(),Set.copyOf(water),Map.copyOf(cells),Set.of(),Set.of(),Set.of(),Set.of(),Set.of());
        return new Survey(map,new Drainage.Data(data,renewal));
    }
    private static Set<BlockPos> immediate(WaterSurvey.MapView map,BlockPos p) {
        var search=new SpongeSearch(p,map::cell);while(search.result()==null)search.advance(128);
        var set=new HashSet<>(search.result().absorbed());if(map.water().contains(p))set.add(p);return set;
    }
    private void renewalFixture(ServerLevel l,BlockPos o,boolean renewal) {
        l.getGameRules().set(GameRules.WATER_SOURCE_CONVERSION,renewal,l.getServer());
        var path=new HashSet<BlockPos>();for(int x=1;x<=7;x++)path.add(o.east(x));path.add(o.east(6).south());
        for(int x=-1;x<=8;x++)for(int z=-1;z<=2;z++) {
            var p=o.offset(x,0,z);l.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            l.setBlock(p,path.contains(p)||p.equals(o)?Blocks.AIR.defaultBlockState():Blocks.STONE.defaultBlockState(),2);
        }
        for(int x=1;x<=5;x++)l.setBlock(o.east(x),Fluids.WATER.getFlowing(7).createLegacyBlock(),2);
        for(var p:List.of(o.east(6),o.east(7),o.east(6).south()))l.setBlockAndUpdate(p,Blocks.WATER.defaultBlockState());
        var snap=survey(l,path,renewal);var taken=immediate(snap.map,o);
        require(taken.contains(o.east(6))&&!taken.contains(o.east(7))&&!taken.contains(o.east(6).south()),"renewal geometry did not straddle sponge radius");
        var effect=new Drainage(snap.map,path,Set.of(),snap.data).after(path,taken,Set.of(),o);
        require(effect.renewed().contains(o.east(6))==renewal,"source conversion forecast disagrees with assumed rule");
        l.setBlockAndUpdate(o,Blocks.SPONGE.defaultBlockState());
        require(!wet(l,o.east(6))&&l.getFluidState(o.east(7)).isSource()&&l.getFluidState(o.east(6).south()).isSource(),"actual sponge did not remove the intended center source");
        renewOrigin=o;renewTarget=o.east(6);due=l.getGameTime()+70;
    }
    private void serverChecks(ServerLevel l,net.minecraft.server.level.ServerPlayer sp) {
        try {
            if(serverPhase==0) {
                base=new BlockPos(Integer.getInteger("sponge.fixtureX",-8),sp.blockPosition().getY()+24,Integer.getInteger("sponge.fixtureZ",0));
                renewalFixture(l,base.above(24),true);serverPhase=1;
            } else if(serverPhase==1&&l.getGameTime()>=due) {
                require(l.getFluidState(renewTarget).isSource(),"vanilla renewal-on did not recreate target source");
                System.out.println("DRAINAGE VANILLA: supported two-neighbour source re-created with renewal on");
                renewalFixture(l,base.above(36),false);serverPhase=2;
            } else if(serverPhase==2&&l.getGameTime()>=due) {
                require(!l.getFluidState(renewTarget).isSource(),"vanilla renewal-off still recreated source");
                System.out.println("DRAINAGE VANILLA: renewal off leaves no re-created source (flow may return)");
                l.getGameRules().set(GameRules.WATER_SOURCE_CONVERSION,true,l.getServer());
                channel=base.above(48);
                for(int x=-8;x<=8;x++)for(int z=-1;z<=1;z++) {
                    var p=channel.offset(x,0,z);l.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
                    l.setBlock(p,(Math.abs(x)==8||z!=0?Blocks.STONE:Blocks.AIR).defaultBlockState(),2);
                }
                l.setBlockAndUpdate(channel.west(7),Blocks.WATER.defaultBlockState());
                l.setBlockAndUpdate(channel.east(7),Blocks.WATER.defaultBlockState());due=l.getGameTime()+100;serverPhase=3;
            } else if(serverPhase==3&&l.getGameTime()>=due) {
                var water=new HashSet<BlockPos>();for(int x=-7;x<=7;x++){var p=channel.offset(x,0,0);if(wet(l,p))water.add(p);}
                require(water.size()>=13,"two-source channel failed to spread: "+water.size());
                require(water.stream().filter(p->l.getFluidState(p).isSource()).count()==2,"channel has not exactly two sources");
                var snap=survey(l,water,true);var spots=List.of(new DrainRoute.Spot(channel.west(7),channel.west(7).below(),true),new DrainRoute.Spot(channel.east(7),channel.east(7).below(),true),new DrainRoute.Spot(channel,channel.below(),true));
                var plan=DrainRoute.plan(snap.map,spots,Map.of(),null,snap.data);require(plan.steps().size()==2&&plan.drainage().sources()==2&&plan.unplanned()==0,"connected two-source channel route not two: "+plan.steps().size());
                for(var step:plan.steps())l.setBlockAndUpdate(step.spot().pos(),Blocks.SPONGE.defaultBlockState());
                due=l.getGameTime()+95;serverPhase=4;
            } else if(serverPhase==4&&l.getGameTime()>=due) {
                for(int x=-7;x<=7;x++)require(!wet(l,channel.offset(x,0,0)),"two source route left persistent flowing water");
                System.out.println("DRAINAGE VANILLA: two-source channel selected two sites and settled entirely dry");
                var slab=base.above(60);l.setBlock(slab.below(),Blocks.STONE.defaultBlockState(),2);
                l.setBlock(slab,Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true),2);
                var snap=survey(l,Set.of(slab),true);
                var plan=DrainRoute.plan(snap.map,List.of(new DrainRoute.Spot(slab.east(),slab.east().below(),true)),Map.of(),null,snap.data);
                require(plan.drainage().sources()==1&&plan.steps().size()==1,"waterlogged source lost its source identity");
                l.setBlockAndUpdate(slab.east(),Blocks.SPONGE.defaultBlockState());
                require(l.getBlockState(slab).is(Blocks.OAK_SLAB)&&!wet(l,slab),"actual sponge failed to dry retained slab");
                System.out.println("DRAINAGE VANILLA: waterlogged source removed; slab retained");
                // A single real elevated source falls to a wide clean floor. No baked
                // puddle states: vanilla itself must create and later remove the flow.
                for(int x=-12;x<=12;x++)for(int z=-12;z<=12;z++) {
                    var p=base.offset(x,0,z);l.setBlock(p.below(),Blocks.GRASS_BLOCK.defaultBlockState(),2);l.setBlock(p,Blocks.AIR.defaultBlockState(),2);
                }
                source=base.above(8);l.setBlock(source.west(),Blocks.STONE.defaultBlockState(),2);
                l.setBlockAndUpdate(source,Blocks.WATER.defaultBlockState());due=l.getGameTime()+160;
                sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,16));sp.inventoryMenu.broadcastChanges();
                sp.getAbilities().flying=true;sp.onUpdateAbilities();sp.teleportTo(base.getX()+5.5,base.getY()+12,base.getZ()+4.5);
                serverPhase=5;
            } else if(serverPhase==5&&l.getGameTime()>=due) {
                waterfallWater=count(l,false);waterfallSources=count(l,true);
                require(waterfallWater>100&&waterfallSources==1,"vanilla waterfall fixture invalid: "+waterfallWater+" water / "+waterfallSources+" sources");serverPhase=6;
            } else if(serverPhase==6&&target!=null&&l.getBlockState(target).is(Blocks.WET_SPONGE)) {
                clicked=true;require(!wet(l,source),"recommended real sponge did not remove sole source");due=l.getGameTime()+170;serverPhase=7;
            } else if(serverPhase==7&&l.getGameTime()>=due) {
                int water=count(l,false);require(water==0,"single-source waterfall did not settle dry after real click: "+water);
                settled=true;System.out.println("DRAINAGE VANILLA: real source-reaching sponge, all "+waterfallWater+" actual water blocks eventually dry");serverPhase=8;
            }
        }catch(Throwable t){error=t;}
    }
    private int count(ServerLevel l,boolean onlySource) {
        int n=0;for(int x=-10;x<=10;x++)for(int z=-10;z<=10;z++)for(int y=0;y<=9;y++) {
            var f=l.getFluidState(base.offset(x,y,z));if(f.is(FluidTags.WATER)&&(!onlySource||f.isSource()))n++;
        }return n;
    }
    void update(Minecraft mc) {
        tick++;require(tick<1900,"drainage probe timed out phase "+phase+" server "+serverPhase);if(error!=null)throw new AssertionError("drainage fixture",error);
        var server=Objects.requireNonNull(mc.getSingleplayerServer());var id=mc.player.getUUID();
        if(tick>25&&tick%5==0&&serverPhase<8)server.execute(()->{var sp=server.getPlayerList().getPlayer(id);serverChecks(sp.level(),sp);});
        if(serverPhase<5||base==null)return;
        if(mc.player.getAbilities().mayfly&&!mc.player.getAbilities().flying){mc.player.getAbilities().flying=true;mc.player.onUpdateAbilities();}
        var r=AreaPlanner.result();
        if(tick%100==0)System.out.printf("DRAINAGE phase=%d t=%d server=%d result=%s%n",phase,tick,serverPhase,r==null?"-":r.pocket().size()+" water / "+r.steps().size()+" sites / "+r.drainage());
        if(phase==0&&serverPhase>=6) {
            if(Math.abs(mc.player.getY()-(base.getY()+12))>.3){if(tick%10==0)server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(base.getX()+5.5,base.getY()+12,base.getZ()+4.5));return;}
            aim(mc,Vec3.atCenterOf(base.east(3).south(2)));if(mc.player.getMainHandItem().is(Items.SPONGE)&&AreaPlanner.showSelectHint()){click(SpongePlanner.areaKey);phase=1;changed=tick;}
        }else if(phase==1&&r!=null) {
            require(r.drainage().sources()==1&&r.drainage().flowing()>80,"client failed to survey actual source and downstream water: "+r.drainage());
            require(r.steps().size()==1,"single source planned "+r.steps().size()+" sponges");
            var first=r.steps().getFirst();require(first.sources()==1&& (first.spot().pos().equals(source)||first.drain().absorbed().contains(source)),"next placement misses real source");
            pinned=r;surveys=AreaPlanner.surveyCount();aim(mc,Vec3.atCenterOf(first.spot().pos()));badgeCenters.clear();phase=2;changed=tick;
        }else if(phase==2) {
            require(r==pinned&&AreaPlanner.surveyCount()==surveys,"camera motion rebuilt selected source route");
            if(tick>changed+4&&tick<=changed+25)mc.player.setPos(mc.player.getX()+.018,mc.player.getY(),mc.player.getZ());
            if(tick>changed+30) {
                var points=List.copyOf(badgeCenters);boolean fractional=points.stream().anyMatch(v->Math.abs(v.x-Math.rint(v.x))>.005||Math.abs(v.y-Math.rint(v.y))>.005);
                boolean smooth=false;for(int i=1;i<points.size();i++){double d=points.get(i).distanceTo(points.get(i-1));if(d>.002&&d<.99)smooth=true;}
                require(points.size()>5&&fractional&&smooth,"floating tag still snapped to GUI pixels: "+points.size()+" samples, fractional="+fractional+" subpixel="+smooth);
                require(GameProbe.areaSpongeLabel!=null&&GameProbe.areaSpongeLabel.contains(": 1"),"visible source sponge count was not one: "+GameProbe.areaSpongeLabel);
                System.out.println("DRAINAGE CLIENT: one source / "+r.drainage().flowing()+" flow, one marked sponge; tag has fractional GUI movement, samples="+points.size());
                screenshot(mc,"source-one-sponge");var spot=r.steps().getFirst().spot();target=spot.pos();
                var normal=Vec3.atCenterOf(spot.pos()).subtract(Vec3.atCenterOf(spot.support())).normalize();var eye=spot.hit().add(normal.scale(3));
                server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(eye.x,eye.y-1.62,eye.z));phase=3;changed=tick;
            }
        }else if(phase==3&&r==pinned) {
            aim(mc,r.steps().getFirst().spot().hit());if(tick>changed+8&&AreaPlanner.aimingAtNext(mc,target)){click(mc.options.keyUse);phase=4;changed=tick;}
        }else if(phase==4&&clicked&&settled&&r!=null&&r.steps().isEmpty()) {
            require(AreaPlanner.surveyCount()==surveys,"expected source drainage triggered a full survey");
            System.out.println("SPONGE PROBE PASS: source-aware vanilla drainage, renewal on/off, waterlogged, stable route and fractional badges");mc.stop();phase=5;
        }
    }
}
