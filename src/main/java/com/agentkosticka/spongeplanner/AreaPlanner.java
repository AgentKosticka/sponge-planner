package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.concurrent.*;

/** A selected body of water stays pinned while the player looks for a place to stand. */
final class AreaPlanner {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r,"Sponge Planner: drainage estimates"); t.setDaemon(true); return t;
    });
    private static final Direction[] SIDES = Direction.values();
    private static AreaPlanner selected;
    private static int clock,ruleCheckAt;
    private static volatile RuleObservation integratedRule;
    private record RuleObservation(ClientLevel level,boolean renewal) {}
    private static boolean sourceRenewal(ClientLevel level) {
        var known=integratedRule;
        return known!=null&&known.level()==level?known.renewal():SpongePlanner.SETTINGS.assumeSourceRenewal;
    }
    static boolean renewalAssumed(){return selected!=null&&(integratedRule==null||integratedRule.level()!=selected.level);}
    static boolean renewalEnabled(){return selected!=null&&selected.renewal;}
    private static void pollRule(Minecraft mc) {
        if(mc.level==null||mc.getSingleplayerServer()==null){integratedRule=null;ruleCheckAt=0;return;}
        var level=mc.level;
        if(clock<ruleCheckAt)return;
        ruleCheckAt=clock+20;
        var dimension=level.dimension();var server=mc.getSingleplayerServer();
        server.execute(()->{
            var world=server.getLevel(dimension);
            if(world!=null)integratedRule=new RuleObservation(level,world.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.WATER_SOURCE_CONVERSION));
        });
    }
    static boolean used;
    private static boolean selectHint, keyReady;
    static boolean showSelectHint() { return selectHint; }
    static boolean keyReady() { return keyReady; }
    private final ClientLevel level;
    private final BlockPos anchor;
    private final LinkedHashSet<BlockPos> memory = new LinkedHashSet<>();
    private final SurveyChanges<net.minecraft.world.level.block.state.BlockState> changes = new SurveyChanges<>();
    private final Map<BlockPos,WaterObservation> knowledge=new HashMap<>();
    private Map<BlockPos,VerifiedSpot> spots=Map.of();
    private Capture capture;
    private Future<DrainRoute.Result> pending;
    private int consumedPreview;
    private boolean reconcileAtEnd;
    private final Set<BlockPos> confirmedUpdates=new HashSet<>();
    private java.util.concurrent.atomic.AtomicReference<DrainRoute.Result> preview;
    private boolean wallsEnabled=SpongePlanner.SETTINGS.showDivider;
    private DrainRoute.Result display;
    private DrainRoute.Divider divider;
    private int refreshAt, dirtySince=-1, maxWaterBlocks;
    private final Set<ChunkKey> surveyChunks=new HashSet<>();
    private record ChunkKey(int x,int z) { ChunkKey(BlockPos p){this(p.getX()>>4,p.getZ()>>4);} }
    private int deltaAt, deltaStart=-1, settleUntil, verifyAt, dryConfirmUntil;
    private BlockPos serverConfirmed,dryAwait;
    private boolean projected;
    private final Map<BlockPos,Delta> deltas=new LinkedHashMap<>();
    private final Map<BlockPos,Integer> expectedWater=new LinkedHashMap<>();
    private final Set<BlockPos> verifyWater=new LinkedHashSet<>();
    private final Map<BlockPos,Mismatch> verifyMismatch=new HashMap<>();
    private record Mismatch(int code,int first,int checks) {}
    private record Delta(WaterObservation before,WaterObservation after) {}
    private boolean click=SpongePlanner.SETTINGS.midairClick;
    private boolean midair = SpongePlanner.SETTINGS.midairPlanning;
    private boolean renewal;
    private boolean needsSurvey=true, visible, unavailable;
    private int recheckAt;
    private int surveys; // Client probe counter
    private WallGuide guide;
    private int completeAt;
    private DrainRoute.Divider automatic(){
        var wall=display==null?null:display.suggestion();
        return wallsEnabled && divider==null && wall!=null && wall.automatic()?wall:null;
    }
    record WallGuide(Set<BlockPos> unfinished, int unseen) {}
    static WallGuide construction() { return selected==null?null:selected.guide; }
    private Snapshot last;
    private record Snapshot(WaterSurvey.MapView map,List<DrainRoute.Spot> spots,Map<BlockPos,Float> heights,boolean remembered,Drainage.Data drainage,Vec3 eye,Map<BlockPos,WaterObservation> observed) {}
    private record VerifiedSpot(DrainRoute.Spot spot,WaterObservation origin,WaterObservation support) {}

    private AreaPlanner(ClientLevel level, BlockPos anchor) {
        this.level = level; this.anchor = anchor.immutable(); memory.add(this.anchor);
        surveyChunks.add(new ChunkKey(anchor));
        maxWaterBlocks=SpongePlanner.SETTINGS.maxWaterBlocks; renewal=sourceRenewal(level); refreshAt=clock;
    }

    static boolean selected() { return selected != null; }
    static DrainRoute.Result result() { return selected == null || !selected.visible ? null : selected.display; }
    static DrainRoute.Result constructionForecast() {
        return selected==null || selected.guide==null || selected.display==null || selected.display.modeled()==null && selected.automatic()==null ? null : selected.display;
    }
    static boolean hasDivider() { return selected != null && (selected.divider != null || selected.automatic()!=null); }
    static boolean unavailable() { return selected!=null && selected.unavailable; }
    static boolean remembered() { return selected!=null && (selected.changes.hasUnverified()
            || selected.last!=null && selected.last.remembered()); }
    static boolean refreshing() { return selected!=null && selected.display!=null && (selected.needsSurvey||selected.capture!=null||selected.pending!=null); }
    static boolean settling() { return selected!=null && selected.projected && (clock<selected.settleUntil||!selected.verifyMismatch.isEmpty()); }
    static boolean projected() { return selected!=null && selected.projected; }
    static Drainage.Data surveyedData(){return selected==null||selected.last==null?null:selected.last.drainage();}
    static int surveyCount() { return selected==null?0:selected.surveys; }

    static void blockChanged(ClientLevel level,BlockPos pos) {
        if(selected!=null && selected.level==level) selected.changes.note(pos);
    }
    static void serverBlock(ClientLevel level,BlockPos pos,net.minecraft.world.level.block.state.BlockState state){
        var a=selected;
        if(a==null||a.level!=level||a.display==null||a.display.modeled()!=null||a.display.steps().isEmpty())return;
        if(!a.display.steps().getFirst().spot().pos().equals(pos)) {
            if(state.is(net.minecraft.world.level.block.Blocks.WET_SPONGE)
                    && a.display.steps().stream().anyMatch(s->s.spot().pos().equals(pos)))
                a.confirmedUpdates.add(pos.immutable());
            return;
        }
        if(state.is(net.minecraft.world.level.block.Blocks.SPONGE)||state.is(net.minecraft.world.level.block.Blocks.WET_SPONGE)){
            a.serverConfirmed=pos.immutable();a.changes.note(pos);
        }
    }

    static void chunkLoaded(ClientLevel level,int chunkX,int chunkZ) {
        if(selected!=null && selected.level==level) selected.changes.chunk(chunkX,chunkZ);
    }

    static void settingsChanged() {
        if(!SpongePlanner.SETTINGS.enabled) { clear(); return; }
        if(selected==null) return;
        if(selected.midair!=SpongePlanner.SETTINGS.midairPlanning || selected.click!=SpongePlanner.SETTINGS.midairClick) {
            selected.click=SpongePlanner.SETTINGS.midairClick;
            selected.midair=SpongePlanner.SETTINGS.midairPlanning;
            selected.spots=Map.of();
            selected.display=null;
            selected.cancel();
            selected.requestSurvey(false);
        }
        if(selected.maxWaterBlocks!=SpongePlanner.SETTINGS.maxWaterBlocks) {
            selected.maxWaterBlocks=SpongePlanner.SETTINGS.maxWaterBlocks; selected.cancel(); selected.requestSurvey(false);
        }
        if(selected.renewal!=sourceRenewal(selected.level)) {
            selected.renewal=sourceRenewal(selected.level); selected.replan();
        }
        if(selected.wallsEnabled!=SpongePlanner.SETTINGS.showDivider) {
            selected.wallsEnabled=SpongePlanner.SETTINGS.showDivider;
            selected.divider=null; selected.guide=null; selected.replan();
        }
    }

    static void clear() {
        if (selected != null) selected.cancel();
        selected = null;
    }

    private void cancel() {
        if (pending != null) pending.cancel(true);
        pending = null; preview=null; capture = null;
    }

    private void requestSurvey(boolean debounce) {
        // Coalesce fluid updates while the current route stays visible.
        needsSurvey=true;
        if(!debounce) { dirtySince=-1; refreshAt=clock; return; }
        if(dirtySince<0) dirtySince=clock;
        refreshAt=Math.min(clock+30,dirtySince+160);
    }

    private void submit() {
        var snapshot=last; var virtual=divider;
        boolean walls=SpongePlanner.SETTINGS.showDivider;
        var eye=Minecraft.getInstance().player.getEyePosition();
        var drainage=snapshot.drainage().withRenewal(renewal);
        consumedPreview=0;
        var progress=new java.util.concurrent.atomic.AtomicReference<DrainRoute.Result>();
        preview=virtual==null && display==null && snapshot.map().water().size()>1536?progress:null;
        boolean publish=preview!=null;
        pending=WORKER.submit(()->{
            var ordered=new LinkedHashSet<>(DrainRoute.sample(snapshot.spots(),snapshot.eye(),snapshot.map().seed(),snapshot.map().water(),drainage.sources()));
            ordered.addAll(snapshot.spots());
            return DrainRoute.plan(snapshot.map(),List.copyOf(ordered),snapshot.heights(),virtual,drainage,eye,walls,publish?progress::set:null);
        });
    }

    private void replan() {
        // Divider previews reuse the selected pool.
        if(projected || automatic()!=null){ requestSurvey(false); return; }
        if(needsSurvey || capture!=null || last==null) return;
        if(pending!=null) pending.cancel(true);
        projected=false; clearExpected(); submit();
    }

    static boolean update(Minecraft mc) {
        clock++;pollRule(mc);
        if (selected != null && (mc.level != selected.level || mc.player == null || !mc.player.isAlive()
                || !SpongePlanner.SETTINGS.enabled)) clear();
        boolean active=SpongePlanner.active(mc);
        keyReady=(active || selected!=null) && SpongePlanner.usableKey(mc,SpongePlanner.areaKey);
        while (SpongePlanner.areaKey.consumeClick()) {
            if (mc.gui.screen()!=null || mc.player==null || mc.gui.hud.isHidden()) continue;
            if (!keyReady) { if (active || selected!=null) SpongePlanner.warnKey(mc); continue; }
            if (selected != null) {
                if ((active || selected.guide!=null) && mc.player.isShiftKeyDown()) {
                    if(selected.automatic()!=null)continue;
                    if (selected.divider != null) { selected.divider = null; selected.guide=null; selected.replan(); }
                    else if (SpongePlanner.SETTINGS.showDivider && selected.display != null && selected.display.suggestion() != null) {
                        selected.divider = selected.display.suggestion(); selected.replan();
                    } else mc.player.sendSystemMessage(SpongePlanner.text("area.no_divider"));
                } else clear();
            } else if (active) {
                var seed = aimAtWater(mc);
                if (seed != null) { ruleCheckAt=clock;pollRule(mc);used = true; selected = new AreaPlanner(mc.level,seed); }
                else mc.player.sendSystemMessage(SpongePlanner.text("area.aim_water"));
            }
        }
        if (selected==null) {
            selectHint=active && keyReady && SpongePlanner.SETTINGS.showLabel && aimAtWater(mc)!=null;
            return false;
        }
        selectHint=false;
        boolean actualRenewal=sourceRenewal(selected.level);
        if(selected.renewal!=actualRenewal){selected.renewal=actualRenewal;selected.replan();}
        selected.unavailable=!selected.hasLoadedSurveyChunk();
        selected.visible=active && !selected.unavailable;
        if(selected.automatic()!=null && !selected.needsSurvey && selected.capture==null && selected.pending==null && !selected.unavailable && (active || selected.canBuildGuide(mc))){
            if(selected.guide==null || clock%3==0)selected.measureWall(mc);
            if(selected.automatic()!=null)return true;
        }
        if (!selected.visible) {
            // Block updates queue while the preview is hidden.
            if (!selected.unavailable && selected.canBuildGuide(mc)) {
                if (selected.guide==null || clock%3==0) selected.measureWall(mc);
                return true;
            }
            selected.guide=null; return true;
        }
        selected.guide=null;
        selected.advance(mc);
        return true;
    }

    private boolean hasLoadedSurveyChunk() {
        // The seed can unload while the far end of the pool stays loaded.
        if(VisibleWater.chunkLoaded(level,anchor))return true;
        for(var c:surveyChunks)if(level.getChunkSource().hasChunk(c.x(),c.z()))return true;
        return false;
    }

    private boolean canBuildGuide(Minecraft mc) {
        if (divider==null && automatic()==null || mc.gui.screen()!=null || mc.gui.hud.isHidden() || SpongePlanner.SETTINGS.opacity<=0
                || mc.getCameraEntity()!=mc.player || mc.player.isSpectator() || !mc.player.mayBuild()) return false;
        var held=mc.player.getMainHandItem();
        if (held.isEmpty()) held=mc.player.getOffhandItem();
        return held.getItem() instanceof BlockItem && !held.is(Items.WET_SPONGE) && !held.is(Items.SPONGE);
    }

    private void measureWall(Minecraft mc) {
        var open=new LinkedHashSet<BlockPos>(); int unseen=0;
        var eye=mc.player.getEyePosition();
        var layout=automatic();
        if(layout!=null){
            // These cells were surveyed as water. Keep their markers until a
            // full block occupies each position, including submerged courses.
            for(var p:layout.blocks()){
                if(!VisibleWater.chunkLoaded(level,p)){unseen++;continue;}
                var state=level.getBlockState(p);
                if(!state.getFluidState().isEmpty() || !state.isCollisionShapeFullBlock(level,p))open.add(p);
            }
            guide=new WallGuide(Set.copyOf(open),unseen);
            if(!open.isEmpty() || unseen>0){completeAt=0;return;}
            if(completeAt==0){completeAt=clock+5;return;}
            if(clock<completeAt)return;
            for(var p:layout.blocks()){
                var state=level.getBlockState(p);
                changes.observe(p,state);
                knowledge.put(p,WaterObservation.seen(level,p,state));
                deltas.remove(p);
                memory.remove(p);
            }
            display=DrainRoute.afterConstruction(display,last.heights());
            projected=true;
            completeAt=0;
            guide=null;
            return;
        }
        for (var p:divider.blocks()) {
            if (!VisibleWater.chunkLoaded(mc.level,p) || !VisibleWater.canSee(mc.level,mc.player,eye,p)) { unseen++; continue; }
            var state=mc.level.getBlockState(p);
            if (!state.getFluidState().isEmpty() || !state.isCollisionShapeFullBlock(mc.level,p)) open.add(p);
        }
        guide=new WallGuide(Set.copyOf(open),unseen);
    }

    private static BlockPos aimAtWater(Minecraft mc) {
        Vec3 start = mc.player.getEyePosition(), end = start.add(mc.player.getViewVector(1).scale((mc.options.getEffectiveRenderDistance()+1)*16.0));
        if (!VisibleWater.loaded(mc.level,start,end)) {
            // Clip the ray at the last loaded chunk.
            double low=0, high=1;
            for (int i=0;i<12;i++) {
                double mid=(low+high)*.5;
                if (VisibleWater.loaded(mc.level,start,start.lerp(end,mid))) low=mid; else high=mid;
            }
            if (low==0) return null;
            end=start.lerp(end,low);
        }
        var hit = mc.level.clip(new ClipContext(start,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,mc.player));
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        for (BlockPos p : List.of(hit.getBlockPos(),hit.getBlockPos().relative(hit.getDirection()))) {
            if (VisibleWater.chunkLoaded(mc.level,p) && VisibleWater.canSee(mc.level,mc.player,start,p)
                    && VisibleWater.classify(mc.level.getBlockState(p)).absorbable()) return p.immutable();
        }
        return null;
    }

    private void advance(Minecraft mc) {
        // Check changed cells before advancing the route.
        if(changes.pending() && clock>=recheckAt) {
            Vec3 now=mc.player.getEyePosition();
            if(display!=null&&!display.steps().isEmpty()) changes.prioritize(display.steps().getFirst().spot().pos());
            changes.advance(128,System.nanoTime()+1_800_000,p->VisibleWater.chunkLoaded(mc.level,p)?mc.level.getBlockState(p):null,
                    p->VisibleWater.canSee(mc.level,mc.player,now,p),(p,state)-> {
                        var actual=WaterObservation.seen(level,p,state); var previous=knowledge.put(p,actual);
                        if(!actual.sameMaterial(previous)) {
                            deltas.merge(p,new Delta(previous,actual),(a,b)->new Delta(a.before(),b.after()));
                            if(deltaStart<0)deltaStart=clock;
                            deltaAt=clock;
                        }
                        return false;
                    });
            recheckAt=clock+2;
        }
        consumePlacement();
        while(display!=null && !display.steps().isEmpty()
                && confirmedUpdates.remove(display.steps().getFirst().spot().pos())){
            serverConfirmed=display.steps().getFirst().spot().pos();
            consumePlacement();
        }
        if(dryAwait!=null&&clock>=dryConfirmUntil){dryAwait=null;requestSurvey(true);}
        // Server updates for one placement can span several packets.
        if(!deltas.isEmpty() && (clock>=deltaAt+7||clock>=deltaStart+24)) {
            boolean dirty=false;
            for(var entry:deltas.entrySet()) {
                var p=entry.getKey();var d=entry.getValue();
                if(d.after().sameMaterial(d.before()))continue;
                // The active survey already covers these changes.
                if(capture!=null) {
                    var sampled=capture.visible.sampled(p);
                    if(sampled==null||d.after().sameMaterial(sampled))continue;
                } else if(pending!=null&&last!=null&&d.after().sameMaterial(last.observed().get(p)))continue;
                if(!accept(p,d)) {
                    dirty=true;
                    if(Boolean.getBoolean("sponge.traceRoute"))System.out.println("SPONGE DIRTY "+clock+" "+p+" "+(d.before()==null?"unknown":d.before().state())+" -> "+d.after().state()+" expected="+expectedWater.get(p)+" original="+memory.contains(p));
                }
            }
            deltas.clear();deltaStart=-1;
            if(dirty) requestSurvey(true);
        }
        verifySettled(mc);
        if(preview!=null && pending!=null && !pending.isDone()){
            var latest=preview.getAndSet(null);
            if(latest!=null){
                display=remainingPreview(latest);
                memory.addAll(latest.pocket());
            }
        }
        if (pending != null && pending.isDone()) {
            preview=null;
            try {
                display = remainingPreview(pending.get());
                if(consumedPreview==0){projected=false; clearExpected();}
                else if(display.steps().isEmpty() && display.unplanned()>0)requestSurvey(true);
                consumedPreview=0;
                completeAt=0;
                if(automatic()!=null)measureWall(mc);
                // Keep both sides in memory during a divider preview.
                if (divider != null && display.modeled() == null) divider = null;
                var actual=display.survey();
                memory.clear();
                if(!actual.sealed().contains(anchor)) memory.add(anchor);
                memory.addAll(actual.water()); memory.addAll(actual.bridges()); memory.addAll(actual.unseenHistory());
                surveyChunks.clear();for(var p:memory)surveyChunks.add(new ChunkKey(p));
                var observed=new HashSet<>(actual.cells().keySet());
                for(var v:spots.values()) { observed.add(v.spot().pos()); observed.add(v.spot().support()); }
                java.util.function.Predicate<BlockPos> relevant=p->observed.contains(p)||memory.contains(p)
                        ||Arrays.stream(SIDES).anyMatch(d->memory.contains(p.relative(d)));
                changes.retain(relevant); knowledge.keySet().removeIf(p->!relevant.test(p));
            } catch (CancellationException ignored) {
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); clear(); return;
            } catch (ExecutionException e) {
                org.slf4j.LoggerFactory.getLogger("sponge-planner").error("Could not plan this water area",e.getCause());
                clear(); return;
            }
            pending=null;
        }
        if (pending != null || capture==null && (!needsSurvey || clock < refreshAt)) return;
        if (capture == null) {
            dirtySince=-1; needsSurvey=false;
            var seeds=new ArrayList<>(memory); seeds.sort(Comparator.comparingDouble(anchor::distSqr));
            capture = new Capture(mc,anchor,maxWaterBlocks,seeds,mc.player.getEyePosition(),changes,knowledge,spots,surveyChunks); surveys++;
        }
        if (capture.advance(mc)) {
            var map=capture.survey.result(); var remembered=!capture.visible.remembered().isEmpty();
            if(remembered) {
                // Remembered blocks make the forecast partial.
                var blind=new HashSet<>(map.blind()); blind.addAll(map.water()); blind.addAll(map.bridges());
                map=new WaterSurvey.MapView(map.seed(),map.water(),map.cells(),map.open(),Set.copyOf(blind),
                        map.bridges(),map.unseenHistory(),map.sealed());
            }
            spots=Map.copyOf(capture.valid);
            var drainage=capture.visible.drainage(renewal);
            last=new Snapshot(map,capture.spots(),Map.copyOf(capture.visible.heights()),remembered,drainage,capture.eye,capture.visible.observedSnapshot());
            capture=null; submit();
        }
    }

    private DrainRoute.Result remainingPreview(DrainRoute.Result route) {
        for(int i=0;i<consumedPreview && !route.steps().isEmpty();i++)
            route=DrainRoute.advance(route,last.heights());
        return route;
    }

    private final Set<BlockPos> confirmedSponges=new HashSet<>();
    private void clearExpected() {
        reconcileAtEnd=false;confirmedUpdates.clear();
        expectedWater.clear();verifyWater.clear();verifyMismatch.clear();confirmedSponges.clear();
        settleUntil=0;verifyAt=0;dryAwait=null;serverConfirmed=null;dryConfirmUntil=0;
    }

    private void consumePlacement() {
        if(display==null || display.modeled()!=null || display.steps().isEmpty() || divider!=null)return;
        var step=display.steps().getFirst();var pos=step.spot().pos();
        var delta=deltas.get(pos);var actual=delta==null?knowledge.get(pos):delta.after();
        // A completed divider can hide the clicked cell before the next tick.
        if(pos.equals(serverConfirmed) && VisibleWater.chunkLoaded(level,pos)){
            var confirmed=level.getBlockState(pos);
            if(confirmed.is(net.minecraft.world.level.block.Blocks.WET_SPONGE)
                    || confirmed.is(net.minecraft.world.level.block.Blocks.SPONGE))
                actual=WaterObservation.seen(level,pos,confirmed);
        }
        if(actual==null)return;
        boolean wet=actual.state().is(net.minecraft.world.level.block.Blocks.WET_SPONGE)
                &&(pos.equals(serverConfirmed)||delta!=null&&(delta.before()==null||!delta.before().state().is(net.minecraft.world.level.block.Blocks.WET_SPONGE)));
        boolean dry=step.drain().absorbed().isEmpty()&&pos.equals(serverConfirmed)
                &&actual.state().is(net.minecraft.world.level.block.Blocks.SPONGE);
        if(!wet&&!dry)return;
        serverConfirmed=null;dryAwait=null;
        // A streamed route extends the prefix already shown to the player.
        if(preview!=null && pending!=null)consumedPreview++;
        else if(needsSurvey || capture!=null || pending!=null){
            cancel();
            needsSurvey=false;
            reconcileAtEnd=true;
        }
        confirmedSponges.add(pos);
        expectedWater.putAll(step.expectedWater());verifyWater.addAll(step.expectedWater().keySet());
        for(var p:step.expectedWater().keySet())verifyMismatch.remove(p);
        // Allow time for delayed fluid updates.
        settleUntil=clock+(int)Math.min(3600,Math.max(80,step.settleTicks()*2+45));verifyAt=settleUntil;
        display=DrainRoute.advance(display,last==null?Map.of():last.heights());
        memory.addAll(display.pocket());for(var p:display.pocket())surveyChunks.add(new ChunkKey(p));
        projected=true;
        if(display.steps().isEmpty() && pending==null && (display.unplanned()>0 || reconcileAtEnd))
            requestSurvey(true);
    }

    private boolean accept(BlockPos p,Delta d) {
        var before=d.before();var after=d.after();
        if(confirmedSponges.contains(p)&&(after.state().is(net.minecraft.world.level.block.Blocks.WET_SPONGE)||after.state().is(net.minecraft.world.level.block.Blocks.SPONGE)))return true;
        if(display!=null&&!display.steps().isEmpty()&&display.steps().getFirst().spot().pos().equals(p)
                &&display.steps().getFirst().drain().absorbed().isEmpty()&&after.state().is(net.minecraft.world.level.block.Blocks.SPONGE)){
            dryAwait=p;dryConfirmUntil=clock+40;return true;
        }
        if(before==null||!after.fluidChange(before))return false;
        // Fluid updates can extend beyond the predicted sponge footprint.
        // Keep the remaining order while the next site is still usable.
        if(projected && display!=null && !display.steps().isEmpty() && memory.contains(p)){
            expectedWater.putIfAbsent(p,display.waterCodes().getOrDefault(p,0));
            verifyWater.add(p);
            verifyMismatch.remove(p);
            settleUntil=Math.max(settleUntil,clock+25);
            verifyAt=settleUntil;
            return true;
        }
        Integer expected=expectedWater.get(p);
        if(projected&&expected!=null) {
            if(verifyWater.contains(p)||clock<settleUntil) {
                // Check final water levels after the last fluid update.
                verifyWater.add(p);verifyMismatch.remove(p);settleUntil=Math.max(settleUntil,clock+25);verifyAt=settleUntil;
                return true;
            }
            return after.drainage().code()==expected;
        }
        // Small flow changes leave the route valid.
        return before.cell().absorbable()&&after.cell().absorbable()
                &&before.drainage().source()==after.drainage().source()&&before.cell()==after.cell();
    }

    private void verifySettled(Minecraft mc) {
        if(!projected||clock<verifyAt||clock<settleUntil||needsSurvey||capture!=null||pending!=null||verifyWater.isEmpty())return;
        var eye=mc.player.getEyePosition();int work=0;long until=System.nanoTime()+1_200_000;
        var candidates=new ArrayList<>(verifyWater);
        for(var p:candidates) {
            if(work++>=96||System.nanoTime()>until)break;
            if(!VisibleWater.chunkLoaded(level,p)||!VisibleWater.canSee(level,mc.player,eye,p)){
                verifyWater.remove(p);verifyWater.add(p);verifyMismatch.remove(p);continue;
            }
            var fluid=level.getFluidState(p);
            int actual=fluid.is(net.minecraft.tags.FluidTags.WATER)?fluid.isSource()?8:fluid.isFalling()?9:fluid.getAmount():0;
            if(actual!=expectedWater.getOrDefault(p,0)){
                // Tall streams can keep draining after the predicted settling time.
                var old=verifyMismatch.get(p);
                var mismatch=old!=null&&old.code()==actual?new Mismatch(actual,old.first(),old.checks()+1):new Mismatch(actual,clock,1);
                verifyMismatch.put(p,mismatch);
                int grace=actual==8?60:100;
                if(mismatch.checks()>=3&&clock-mismatch.first()>=grace){
                    if(Boolean.getBoolean("sponge.traceRoute"))System.out.println("SPONGE DIVERGED "+clock+" "+p+" actual="+actual+" predicted="+expectedWater.get(p));
                    if(display!=null && !display.steps().isEmpty()){
                        var next=display.steps().getFirst().spot();
                        if(!next.midair() || !next.pos().equals(p) || actual>0){
                            reconcileAtEnd=true;
                            verifyWater.remove(p);verifyMismatch.remove(p);
                            continue;
                        }
                    }
                    requestSurvey(true);return;
                }
                verifyWater.remove(p);verifyWater.add(p);continue;
            }
            verifyMismatch.remove(p);verifyWater.remove(p);
        }
        verifyAt=clock+3;
    }

    private static final class Capture {
        final VisibleWater visible;
        final WaterSurvey survey;
        final Vec3 eye;
        final Map<BlockPos,VerifiedSpot> valid = new LinkedHashMap<>();
        final Map<BlockPos,VerifiedSpot> previousSpots;
        private Iterator<BlockPos> checks;
        Capture(Minecraft mc, BlockPos anchor, int maxWaterBlocks, List<BlockPos> seeds, Vec3 eye,
                SurveyChanges<net.minecraft.world.level.block.state.BlockState> changes,
                Map<BlockPos,WaterObservation> knowledge,Map<BlockPos,VerifiedSpot> previousSpots,Set<ChunkKey> surveyChunks) {
            this.eye = eye; this.previousSpots=previousSpots;
            visible = new VisibleWater(mc.level, mc.player, eye, true,knowledge,(p,o)-> {
                knowledge.put(p,o); changes.observe(p,o.state());surveyChunks.add(new ChunkKey(p));
            },changes::frontier);
            survey = new WaterSurvey(anchor,maxWaterBlocks,seeds,visible,visible::dryPassage);
        }

        boolean advance(Minecraft mc) {
            long until = System.nanoTime()+3_500_000;
            int left = 4096;
            while (survey.result() == null && left > 0 && System.nanoTime() < until) {
                left -= survey.advance(Math.min(left,16));
            }
            if (survey.result() == null) return false;
            if (checks == null) {
                var map = survey.result();
                // Dry spots along the rim can reach waterlogged blocks.
                var test = new LinkedHashSet<>(map.water());
                // Include supports around isolated sources.
                var sources=visible.drainage(false).sources(); boolean sparse=sources.size()<=24;
                for (BlockPos w : map.water()) if (map.cell(w) == SpongeSearch.Cell.WATERLOGGED
                        || sparse && sources.contains(w)
                        || Vec3.atCenterOf(w).distanceToSqr(eye) <= 5*5) {
                    for (Direction d : SIDES) {
                        BlockPos p = w.relative(d);
                        if (map.cell(p) == SpongeSearch.Cell.DRY) test.add(p);
                    }
                }
                checks = test.iterator();
            }
            while (checks.hasNext() && left-- > 0 && System.nanoTime() < until) {
                var p = checks.next();
                var origin=visible.observation(p);
                if(origin==null || !origin.replaceable()) continue;
                if(!visible.wasRemembered(p) && VisibleWater.chunkLoaded(mc.level,p)) {
                    var candidate=Vec3.atCenterOf(p).distanceToSqr(eye)<=64?spot(mc,eye,p):null;
                    if(candidate==null)candidate=knownSpot(mc,p,visible);
                    if((candidate==null || !candidate.inReach() && SpongePlanner.SETTINGS.midairClick) && SpongePlanner.SETTINGS.midairPlanning
                            && origin.state().is(net.minecraft.world.level.block.Blocks.WATER)
                            && survey.result().water().contains(p)) {
                        var center=Vec3.atCenterOf(p);
                        var hit=new BlockHitResult(center,Direction.UP,p,false);
                        if(p.equals(SpongePlanner.placement(mc,hit,false))) {
                            var floating=new DrainRoute.Spot(p,p,center,mc.player.isWithinBlockInteractionRange(p,0));
                            valid.put(p,new VerifiedSpot(floating,origin,origin));
                            continue;
                        }
                    }
                    if(candidate!=null) {
                        var support=visible.wasRemembered(candidate.support())?visible.observation(candidate.support()):visible.observeSupport(candidate.support());
                        // The support shape may have changed since capture.
                        if(support!=null && support.state()==mc.level.getBlockState(candidate.support())
                                && origin.state()==mc.level.getBlockState(p)) {
                            valid.put(p,new VerifiedSpot(candidate,origin,support)); continue;
                        }
                    }
                }
                // Reuse a hidden spot while both blocks still match.
                var old=previousSpots.get(p);
                if(old!=null && old.origin().sameMaterial(origin)) {
                    var support=visible.observation(old.spot().support());
                    if(old.support().sameMaterial(support)) valid.put(p,old);
                }
            }
            return !checks.hasNext();
        }

        List<DrainRoute.Spot> spots() {
            return valid.values().stream().map(VerifiedSpot::spot).toList();
        }

    }

    /** A visible support face the player can approach later. */
    private static DrainRoute.Spot knownSpot(Minecraft mc,BlockPos p,VisibleWater visible) {
        for(var side:SIDES) {
            var support=p.relative(side);var o=visible.observation(support);
            if(o==null||visible.wasRemembered(support)||o.outline().isEmpty())continue;
            var toward=side.getOpposite();
            for(var a:o.outline()) {
                var b=a.move(support);
                double extent=switch(toward.getAxis()) {case X->b.maxX-b.minX;case Y->b.maxY-b.minY;case Z->b.maxZ-b.minZ;};
                var face=b.getCenter().relative(toward,Math.max(0,extent*.5-.001));
                var hit=new BlockHitResult(face,toward,support,false);
                if(p.equals(SpongePlanner.placement(mc,hit,false)))return new DrainRoute.Spot(p,support,face,false);
            }
        }
        return null;
    }

    private static DrainRoute.Spot spot(Minecraft mc, Vec3 eye, BlockPos p) {
        for (Direction side : SIDES) {
            var support = p.relative(side);
            var toward = side.getOpposite();
            if (!VisibleWater.chunkLoaded(mc.level,support)) continue;
            var shape = mc.level.getBlockState(support).getShape(mc.level,support,CollisionContext.of(mc.player));
            if (shape.isEmpty()) continue;
            var boxes=shape.toAabbs();
            // Use the outline so slabs and other partial blocks work.
            for (int i=0; i<Math.min(6,boxes.size()); i++) {
                AABB b=boxes.get(i).move(support);
                double extent=switch (toward.getAxis()) {
                    case X -> b.maxX-b.minX; case Y -> b.maxY-b.minY; case Z -> b.maxZ-b.minZ;
                };
                Vec3 face=b.getCenter().relative(toward,Math.max(0,extent*.5-.001));
                if (eye.subtract(face).dot(toward.getUnitVec3()) <= 0 || !VisibleWater.loaded(mc.level,eye,face)) continue;
                var hit=mc.level.clip(new ClipContext(eye,face,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,mc.player));
                if (hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(support) || hit.getDirection()!=toward
                        || !p.equals(SpongePlanner.placement(mc,hit,false))) continue;
                boolean close=mc.player.isWithinBlockInteractionRange(p,0)
                        && eye.distanceToSqr(hit.getLocation())<=Math.pow(mc.player.blockInteractionRange(),2)+1e-5;
                return new DrainRoute.Spot(p,support,face,close);
            }
        }
        return null;
    }

    enum Aim { AWAY, SNEAK, READY }
    static Aim aimStatus(Minecraft mc,BlockPos next) {
        if (WaterClick.target(mc,mc.hitResult) instanceof BlockHitResult water
                && water!=mc.hitResult && water.getType()==HitResult.Type.BLOCK && water.getBlockPos().equals(next)) return Aim.READY;
        if (!(mc.hitResult instanceof BlockHitResult h) || h.getType()!=HitResult.Type.BLOCK
                || !next.equals(SpongePlanner.placement(mc,h,true))) return Aim.AWAY;
        return SpongeClick.shouldSneak(mc,h.getBlockPos()) ? Aim.SNEAK : Aim.READY;
    }
    static boolean aimingAtNext(Minecraft mc,BlockPos next) { return aimStatus(mc,next)==Aim.READY; }
}
