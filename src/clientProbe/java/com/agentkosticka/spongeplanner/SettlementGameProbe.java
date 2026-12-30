package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import java.util.*;

/** Compare the pure read-only equilibrium to actual vanilla server fluid ticks in a disposable world. */
public final class SettlementGameProbe {
    private static final boolean DEEP=Boolean.getBoolean("sponge.deepProbe");
    private static final int[] SIZES=DEEP?new int[]{12,12,16,16,3}:new int[]{2,10,10,33,33,4};
    private static final boolean[] RENEW=DEEP?new boolean[]{true,true,true,true,true}:new boolean[]{true,true,false,true,false,false};
    private volatile Throwable error;
    private volatile int phase;
    private int tick;
    private BlockPos base,origin;
    private Set<BlockPos> positions,initialWet;
    private WaterSettlement.Result prediction;
    private Map<BlockPos,Integer> prev;
    private long placedAt,stableSince;
    private boolean prepared;
    private DrainRoute.Step second;
    private static void require(boolean valid,String message){if(!valid)throw new AssertionError(message);}
    private static int code(ServerLevel l,BlockPos p){
        var f=l.getFluidState(p);return !f.is(FluidTags.WATER)?0:f.isSource()?8:f.isFalling()?9:f.getAmount();
    }
    private Map<BlockPos,Integer> actual(ServerLevel l){
        var out=new HashMap<BlockPos,Integer>();for(var p:positions){int c=code(l,p);if(c>0)out.put(p,c);}return out;
    }
    private void prepare(ServerLevel l){
        int n=SIZES[phase];boolean renew=RENEW[phase];
        l.getGameRules().set(GameRules.WATER_SOURCE_CONVERSION,renew,l.getServer());
        int depth=DEEP?(phase<2?10:phase==4?14:12):1;
        var o=base.above(phase*16);var domain=new LinkedHashSet<BlockPos>();var wet=new LinkedHashSet<BlockPos>();
        for(int x=-1;x<=n;x++)for(int z=-1;z<=n;z++){
            var p=o.offset(x,0,z);l.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            boolean outside=x<0||x>=n||z<0||z>=n;
            var state=outside?Blocks.STONE.defaultBlockState():Blocks.WATER.defaultBlockState();
            if(phase==5&&x==1&&z==1)state=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
            for(int h=0;h<depth;h++){
                l.setBlock(p.above(h),state,2);
                if(!outside)wet.add(p.above(h));
            }
            for(int y=-1;y<=depth+1;y++)domain.add(p.offset(0,y,0));
        }
        var terrain=new HashMap<BlockPos,Drainage.Cell>();
        for(var p:domain)terrain.put(p,WaterObservation.seen(l,p,l.getBlockState(p)).drainage());
        var state=WaterSettlement.initial(new Drainage.Data(terrain,renew),wet,Set.of());
        origin=o.offset(n/2,0,n/2);if(phase==5)origin=o.offset(2,0,1);
        if(DEEP)origin=phase%2==0?o.offset(n/2,depth/2,n/2):o.above(depth-1);
        if(DEEP && phase%2==0){
            var cells=new HashMap<BlockPos,SpongeSearch.Cell>();
            for(var p:domain)cells.put(p,state.cell(p));
            var map=new WaterSurvey.MapView(o,Set.copyOf(wet),Map.copyOf(cells),Set.of(),Set.of(),Set.of(),Set.of(),Set.of());
            var spots=wet.stream().map(p->new DrainRoute.Spot(p,p,false)).toList();
            var route=DrainRoute.plan(map,spots,Map.of(),null,new Drainage.Data(terrain,true));
            System.out.printf("DEEP ROUTE %dx%dx%d steps=%d unplanned=%d%n",n,n,depth,route.steps().size(),route.unplanned());
            if(phase==4){
                System.out.println("SHAFT "+route.steps().stream().map(s->s.spot().pos().subtract(o)+" dry="+s.durable()+" sources="+s.sources()).toList());
                require(route.steps().size()==2,"shaft should need two placements");
                origin=route.steps().getFirst().spot().pos();second=route.steps().getLast();
            }else require(route.steps().isEmpty(),"refill-only markers");
        }
        var search=new SpongeSearch(origin,state::cell);
        while(search.result()==null)search.advance(128);
        var expectedImmediate=new HashSet<>(search.result().absorbed());expectedImmediate.add(origin);
        prediction=WaterSettlement.afterSponge(state,origin,search.result().absorbed(),renew);
        require(!prediction.limited(),"native fixture solver hit work limit");
        positions=Set.copyOf(domain);initialWet=Set.copyOf(wet);
        l.setBlockAndUpdate(origin,Blocks.SPONGE.defaultBlockState());
        var immediate=new HashSet<>(initialWet);immediate.removeAll(actual(l).keySet());
        require(immediate.equals(expectedImmediate),"immediate vanilla sponge differs: "+immediate.size()+" vs "+expectedImmediate.size());
        if(DEEP)System.out.printf("DEEP %dx%dx%d %s immediate=%d predictedWet=%d%n",n,n,depth,phase==4?"shaft first":phase%2==0?"center":"top corner",immediate.size(),prediction.state().pocketWater().size());
        placedAt=l.getGameTime();stableSince=placedAt;prev=actual(l);prepared=true;
    }
    private void serverTick(ServerLevel l){
        try{
            if(phase>=SIZES.length)return;
            if(!prepared){prepare(l);return;}
            var observed=actual(l);long now=l.getGameTime();
            if(!observed.equals(prev)){prev=observed;stableSince=now;}
            if(now-placedAt<Math.max(80,prediction.ticks()+45)||now-stableSince<35)return;
            var expected=new HashMap<BlockPos,Integer>();
            for(var p:positions){int c=prediction.state().code(p);if(c>0)expected.put(p,c);}
            var mismatch=new ArrayList<String>();for(var p:positions){int a=observed.getOrDefault(p,0),b=expected.getOrDefault(p,0);if(a!=b&&mismatch.size()<15)mismatch.add(p+"="+a+"/"+b);}
            if(DEEP)System.out.printf("DEEP actual wet=%d sources=%d predicted sources=%d%n",observed.size(),observed.values().stream().filter(c->c==8).count(),expected.values().stream().filter(c->c==8).count());
            require(observed.equals(expected),"settled vanilla "+SIZES[phase]+"x"+SIZES[phase]+" renewal="+RENEW[phase]
                    +" actual/predicted wet="+observed.size()+"/"+expected.size()+" mismatches="+mismatch);
            if(phase==5)require(l.getBlockState(base.above(phase*16).offset(1,0,1)).is(Blocks.OAK_SLAB),"sponge destroyed waterlogged slab");
            long sources=observed.values().stream().filter(c->c==8).count();
            System.out.printf("SETTLEMENT VANILLA: %dx%d renewal=%b settled %d wet/%d sources, all %d exact states, virtual %d ticks, real %d ticks%n",
                    SIZES[phase],SIZES[phase],RENEW[phase],observed.size(),sources,positions.size(),prediction.ticks(),now-placedAt);
            if(second!=null){
                origin=second.spot().pos();
                prediction=WaterSettlement.afterSponge(prediction.state(),origin,second.drain().absorbed(),true);
                second=null;
                l.setBlockAndUpdate(origin,Blocks.SPONGE.defaultBlockState());
                placedAt=now;stableSince=now;prev=actual(l);
                return;
            }
            if(DEEP && phase==4)require(observed.isEmpty(),"shaft still wet");
            prepared=false;phase++;
        }catch(Throwable t){error=t;}
    }
    void update(Minecraft mc){
        tick++;require(tick<3400,"settlement oracle timed out phase "+phase);
        if(error!=null)throw new AssertionError("settlement native fixture",error);
        if(phase==SIZES.length){System.out.println(DEEP?"DEEP PASS":"SPONGE PROBE PASS: exact vanilla post-sponge equilibrium, renewal on/off, 2x2, 10x10, 33x33 and waterlogged");mc.stop();return;}
        var server=Objects.requireNonNull(mc.getSingleplayerServer());var id=mc.player.getUUID();
        if(tick>25&&tick%5==0)server.execute(()->{
            var sp=server.getPlayerList().getPlayer(id);if(sp==null)return;
            if(base==null)base=sp.blockPosition().above(24);
            serverTick(sp.level());
        });
    }
}
