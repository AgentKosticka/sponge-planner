package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Objects;

/** Select a real 97-block channel, then move beyond the former radius. */
public final class CapGameProbe {
    public static String limitLabel;
    private volatile BlockPos origin;
    private volatile Throwable error;
    private int tick,phase,changed;
    private DrainRoute.Result pinned;
    private static void require(boolean valid,String message){if(!valid)throw new AssertionError(message);}
    private static void click(KeyMapping key){KeyMapping.click(InputConstants.getKey(key.saveString()));}
    private static void aim(Minecraft mc,Vec3 target){
        var a=target.subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-a.x,a.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(a.y,Math.hypot(a.x,a.z))));
    }
    void update(Minecraft mc){
        tick++;require(tick<1000,"cap probe timed out phase "+phase);
        if(error!=null)throw new AssertionError("cap fixture",error);
        var server=Objects.requireNonNull(mc.getSingleplayerServer());var id=mc.player.getUUID();
        if(tick==30)server.execute(()->{
            try{
                var sp=server.getPlayerList().getPlayer(id);var level=sp.level();var o=sp.blockPosition().above(24);
                for(int x=-49;x<=49;x++) {
                    var p=o.east(x);level.setBlock(p.below(),Blocks.PRISMARINE_BRICKS.defaultBlockState(),2);
                    level.setBlock(p,Math.abs(x)==49?Blocks.STONE.defaultBlockState():Blocks.WATER.defaultBlockState(),2);
                    level.setBlock(p.north(),Blocks.STONE.defaultBlockState(),2);
                    level.setBlock(p.south(),Blocks.STONE.defaultBlockState(),2);
                }
                sp.getInventory().setItem(0,new ItemStack(Items.SPONGE,32));sp.inventoryMenu.broadcastChanges();
                sp.getAbilities().flying=true;sp.onUpdateAbilities();sp.teleportTo(o.getX()+.5,o.getY()+12,o.getZ()+.5);origin=o;
            }catch(Throwable t){error=t;}
        });
        if(origin==null)return;
        if(mc.player.getAbilities().mayfly&&!mc.player.getAbilities().flying){mc.player.getAbilities().flying=true;mc.player.onUpdateAbilities();}
        var r=AreaPlanner.result();
        if(tick%60==0)System.out.printf("CAP phase=%d t=%d water=%s open=%s surveys=%d label=%s%n",phase,tick,r==null?"-":r.pocket().size(),r==null?"-":r.open(),AreaPlanner.surveyCount(),limitLabel);
        if(phase==0){
            if(Math.abs(mc.player.getY()-(origin.getY()+12))>.3||!mc.player.getMainHandItem().is(Items.SPONGE))return;
            aim(mc,Vec3.atCenterOf(origin));phase=1;changed=tick;
        }else if(phase==1){
            aim(mc,Vec3.atCenterOf(origin));
            if(tick>changed+8){click(SpongePlanner.areaKey);phase=2;changed=tick;}
        }else if(phase==2&&r!=null){
            require(r.pocket().size()==97&&!r.open(),"uncapped 97-block channel failed: "+r.pocket().size()+" open="+r.open());
            require(r.pocket().contains(origin.west(48))&&r.pocket().contains(origin.east(48)),"old spatial boundary still active");
            pinned=r;limitLabel=null;
            server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(origin.getX()+43.5,origin.getY()+5,origin.getZ()+.5));
            phase=4;changed=tick;
        }else if(phase==4){
            require(r==pinned&&AreaPlanner.surveyCount()==1,"moving beyond old 32-block distance discarded pinned route");
            aim(mc,Vec3.atCenterOf(origin.east(46)));
            if(tick>changed+45&&mc.player.position().distanceToSqr(Vec3.atCenterOf(origin))>32*32){
                require(limitLabel==null,"stale limit warning after full survey");
                Screenshot.grab(mc.gameDirectory,"channel-far-end.png",mc.gameRenderer.mainRenderTarget(),1,msg->{});
                System.out.println("SPONGE PROBE PASS: 97 blocks, route pinned after moving");
                mc.stop();phase=5;
            }
        }
    }
}
