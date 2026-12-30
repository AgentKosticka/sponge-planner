package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import java.util.*;

public final class DividerGameProbe {
    public static boolean traced, spinning;
    private static final Set<BlockPos> drawn=new HashSet<>();
    public static void mark(AABB box,int color){
        if(Boolean.getBoolean("sponge.gridProbe") && (color&0xffffff)==0xf19150)
            drawn.add(BlockPos.containing(box.getCenter()));
    }
    private int tick,phase,changed;
    private final int n=Integer.getInteger("sponge.gridWidth",12);
    private final int depth=n==12?10:12;
    private volatile BlockPos base;
    private volatile Throwable error;
    private volatile boolean done;
    private DrainRoute.Divider grid;
    private int step;
    private long due;
    private final Map<BlockPos,Integer> expected=new HashMap<>();
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static int code(ServerLevel l,BlockPos p){
        var f=l.getFluidState(p);return f.isEmpty()?0:f.isSource()?8:f.isFalling()?9:f.getAmount();
    }
    private void runStep(ServerLevel level){
        if(done||error!=null||level.getGameTime()<due)return;
        try{
            int mismatches=0,wet=0,sources=0,expectedSources=0;
            for(var e:expected.entrySet()){
                int v=code(level,e.getKey());
                if(v!=e.getValue())mismatches++;
                if(v>0)wet++;
                if(v==8)sources++;
                if(e.getValue()==8)expectedSources++;
            }
            if(mismatches>0)System.out.printf("GRID DIFF step=%d wet=%d mismatch=%d src=%d predicted=%d%n",step,wet,mismatches,sources,expectedSources);
            if(step==grid.route().size()){
                check(wet==0 && expected.values().stream().allMatch(v->v==0),"water left "+wet);
                System.out.printf("GRID PASS %dx%dx%d steps=%d walls=%d water=0%n",n,n,depth,step,grid.blocks().size());
                done=true;return;
            }
            var s=grid.route().get(step++);
            check(code(level,s.spot().pos())>0,"target dry");
            level.setBlockAndUpdate(s.spot().pos(),Blocks.SPONGE.defaultBlockState());
            expected.putAll(s.expectedWater());
            due=level.getGameTime()+Math.max(75,s.settleTicks()+60);
            System.out.printf("GRID placement %d/%d pos=%s dry=%d sources=%d wait=%d%n",step,grid.route().size(),s.spot().pos(),s.durable(),s.sources(),due-level.getGameTime());
        }catch(Throwable failure){error=failure;}
    }
    void update(Minecraft mc){
        tick++;
        if(error!=null)throw new AssertionError("divider test",error);
        if(phase==4){
            var live=AreaPlanner.result();
            check(live!=null,"disappearing route");
            check(AreaPlanner.surveyCount()==1,"unexpected survey while draining");
            int consumed=grid.route().size()-live.steps().size();
            check(consumed>=0 && live.steps().equals(grid.route().subList(consumed,grid.route().size())),
                    "remaining order changed after "+step+" sponges");
        }
        if(done){
            var route=AreaPlanner.result();
            if(route!=null && route.steps().isEmpty() && route.pocket().isEmpty()){
                check(traced,"no yellow tracer drawn");
                System.out.println("GRID CLIENT PASS: yellow tracer drawn, HUD reached zero");mc.stop();
            }
            check(tick<14000,"client route did not finish");
            return;
        }
        check(tick<14000 && (phase==4||tick<1400),"grid timeout phase="+phase);
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        if(tick==30)server.execute(()->{
            var sp=server.getPlayerList().getPlayer(id);var level=sp.level();
            level.getGameRules().set(GameRules.WATER_SOURCE_CONVERSION,true,server);
            var o=sp.blockPosition().above(24).offset(-n/2,0,-n/2);
            for(int x=-1;x<=n;x++)for(int z=-1;z<=n;z++)for(int y=-1;y<depth;y++){
                boolean rim=x<0||x>=n||z<0||z>=n||y<0;
                var p=o.offset(x,y,z);
                level.setBlock(p,(rim?Blocks.STONE:Blocks.WATER).defaultBlockState(),2);
                if(!rim)expected.put(p,8);
            }
            if(n>24)for(int x=0;x<n/2;x++)for(int z=0;z<n;z++)
                level.setBlock(o.offset(x,depth,z),Blocks.STONE.defaultBlockState(),2);
            sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,64));sp.inventoryMenu.broadcastChanges();
            sp.getAbilities().flying=true;sp.onUpdateAbilities();
            sp.teleportTo(o.getX()+n*.5+.2,o.getY()+depth+17,o.getZ()+n*.5+.2);base=o;
        });
        if(base==null)return;
        mc.player.setXRot(90);
        if(!mc.player.getAbilities().flying){mc.player.getAbilities().flying=true;mc.player.onUpdateAbilities();}
        if(phase==0&&tick>80&&AreaPlanner.showSelectHint()){
            KeyMapping.click(InputConstants.getKey(SpongePlanner.areaKey.saveString()));phase=1;
        }else if(phase==1 && AreaPlanner.result()!=null && !AreaPlanner.refreshing()){
            var route=AreaPlanner.result();
            check(route.pocket().size()==n*n*depth,"survey count "+route.pocket().size());
            check(spinning,"missing spinner");
            grid=route.suggestion();
            System.out.printf("GRID survey=%d steps=%d unplanned=%d partition=%b partial=%b open=%b renewal=%b enabled=%b wall=%s%n",route.pocket().size(),route.steps().size(),route.unplanned(),route.partitionRequired(),route.partial(),route.open(),AreaPlanner.renewalEnabled(),SpongePlanner.SETTINGS.showDivider,grid==null?"none":grid.blocks().size());
            check(grid!=null&&grid.automatic(),"no layout");
            check(AreaPlanner.construction()!=null,"guide missing");
            check(HudFeedback.areaRows(route,false,false).size()==2,"HUD");
            changed=tick;phase=2;
        }else if(phase==2 && tick>changed+10){
            check(drawn.containsAll(grid.blocks()),"drawn="+drawn.size()+" needed="+grid.blocks().size());
            System.out.printf("GRID rendered %d markers, planned %d sponges%n",drawn.size(),grid.route().size());
            server.execute(()->{
                var sp=server.getPlayerList().getPlayer(id);
                sp.getInventory().setItem(0,new ItemStack(Items.STONE,64));sp.inventoryMenu.broadcastChanges();
                for(var p:grid.blocks())if(p.getY()<base.getY()+depth/2)
                    sp.level().setBlockAndUpdate(p,Blocks.STONE.defaultBlockState());
            });
            phase=3;changed=tick;
        }else if(phase==3 && tick>changed+15){
            var guide=AreaPlanner.construction();
            check(guide!=null && guide.unfinished().size()==grid.blocks().size()/2,"half-built guide");
            server.execute(()->{
                var sp=server.getPlayerList().getPlayer(id);
                for(var p:grid.blocks()){
                    sp.level().setBlockAndUpdate(p,Blocks.STONE.defaultBlockState());expected.put(p,0);
                }
                sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,64));sp.inventoryMenu.broadcastChanges();
            });
            phase=5;
        }else if(phase==5 && AreaPlanner.result()!=null && !AreaPlanner.result().steps().isEmpty()){
            check(AreaPlanner.result().steps().equals(grid.route()),"route changed after walls");
            check(AreaPlanner.construction()==null,"guide still active");
            check(AreaPlanner.surveyCount()==1,"unexpected survey");
            if(n==16){
                KeyMapping.click(InputConstants.getKey(SpongePlanner.areaKey.saveString()));
                phase=6;return;
            }
            server.execute(()->server.tickRateManager().setTickRate(n>24?400:200));
            phase=4;
        }else if(phase==6 && !AreaPlanner.selected()){
            var target=base.offset(1,depth-1,1);
            var delta=net.minecraft.world.phys.Vec3.atCenterOf(target).subtract(mc.player.getEyePosition());
            mc.player.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
            mc.player.setXRot((float)-Math.toDegrees(Math.atan2(delta.y,Math.hypot(delta.x,delta.z))));
            KeyMapping.click(InputConstants.getKey(SpongePlanner.areaKey.saveString()));
            phase=7;
        }else if(phase==7 && AreaPlanner.result()!=null && !AreaPlanner.refreshing()){
            var r=AreaPlanner.result();
            check(r.pocket().size()==n*n*depth-grid.blocks().size() && r.suggestion()==null && r.unplanned()==0,
                    "resurvey wet="+r.pocket().size()+" unplanned="+r.unplanned());
            System.out.println("GRID RESURVEY PASS wet="+r.pocket().size()+" sections="+r.pockets());
            grid=new DrainRoute.Divider(false,0,grid.blocks(),r.steps());
            server.execute(()->server.tickRateManager().setTickRate(n>24?400:200));
            phase=4;
        }else if(phase==4 && tick%3==0)server.execute(()->runStep(server.getPlayerList().getPlayer(id).level()));
    }
}
