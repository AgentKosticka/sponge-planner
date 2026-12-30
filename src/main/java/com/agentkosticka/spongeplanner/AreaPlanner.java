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
    private static int clock;
    static boolean used;
    private static boolean selectHint, keyReady;
    private static ClientLevel hintLevel;
    private static int checkHintAt;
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
    private DrainRoute.Result display;
    private DrainRoute.Divider divider;
    private int refreshAt, dirtySince=-1, maxWaterBlocks;
    private final Set<ChunkKey> surveyChunks=new HashSet<>();
    private record ChunkKey(int x,int z) { ChunkKey(BlockPos p){this(p.getX()>>4,p.getZ()>>4);} }
    private int deltaAt, deltaStart=-1, settleUntil, verifyAt;
    private boolean projected;
    private final Map<BlockPos,Delta> deltas=new LinkedHashMap<>();
    private final Set<BlockPos> expectedDry=new LinkedHashSet<>(), allowedRefill=new LinkedHashSet<>(), allowedRenewal=new LinkedHashSet<>();
    private record Delta(WaterObservation before,WaterObservation after) {}
    private boolean renewal;
    private boolean needsSurvey=true, visible, unavailable;
    private int recheckAt;
    private int surveys; // For the native regression probe; never used to decide when to survey.
    private WallGuide guide;
    record WallGuide(Set<BlockPos> unfinished, int unseen) {}
    static WallGuide construction() { return selected==null?null:selected.guide; }
    private Snapshot last;
    private record Snapshot(WaterSurvey.MapView map,List<DrainRoute.Spot> spots,Map<BlockPos,Float> heights,boolean remembered,Drainage.Data drainage,Vec3 eye,Map<BlockPos,WaterObservation> observed) {}
    private record VerifiedSpot(DrainRoute.Spot spot,WaterObservation origin,WaterObservation support) {}

    private AreaPlanner(ClientLevel level, BlockPos anchor) {
        this.level = level; this.anchor = anchor.immutable(); memory.add(this.anchor);
        surveyChunks.add(new ChunkKey(anchor));
        maxWaterBlocks=SpongePlanner.SETTINGS.maxWaterBlocks; renewal=SpongePlanner.SETTINGS.assumeSourceRenewal; refreshAt=clock;
    }

    static boolean selected() { return selected != null; }
    static DrainRoute.Result result() { return selected == null || !selected.visible ? null : selected.display; }
    static DrainRoute.Result constructionForecast() {
        return selected==null || selected.guide==null || selected.display==null || selected.display.modeled()==null ? null : selected.display;
    }
    static boolean hasDivider() { return selected != null && selected.divider != null; }
    static boolean unavailable() { return selected!=null && selected.unavailable; }
    static boolean remembered() { return selected!=null && (selected.changes.hasUnverified()
            || selected.last!=null && selected.last.remembered()); }
    static boolean refreshing() { return selected!=null && selected.display!=null && (selected.needsSurvey||selected.capture!=null||selected.pending!=null); }
    static boolean settling() { return selected!=null && selected.projected && clock<selected.settleUntil; }
    static boolean projected() { return selected!=null && selected.projected; }
    static int surveyCount() { return selected==null?0:selected.surveys; }

    static void blockChanged(ClientLevel level,BlockPos pos) {
        if(selected!=null && selected.level==level) selected.changes.note(pos);
    }
    static void chunkLoaded(ClientLevel level,int chunkX,int chunkZ) {
        if(selected!=null && selected.level==level) selected.changes.chunk(chunkX,chunkZ);
    }

    static void settingsChanged() {
        hintLevel=null;
        if(!SpongePlanner.SETTINGS.enabled) { clear(); return; }
        if(selected==null) return;
        if(selected.maxWaterBlocks!=SpongePlanner.SETTINGS.maxWaterBlocks) {
            selected.maxWaterBlocks=SpongePlanner.SETTINGS.maxWaterBlocks; selected.cancel(); selected.requestSurvey(false);
        }
        if(selected.renewal!=SpongePlanner.SETTINGS.assumeSourceRenewal) {
            selected.renewal=SpongePlanner.SETTINGS.assumeSourceRenewal; selected.replan();
        }
        if(!SpongePlanner.SETTINGS.showDivider && selected.divider!=null) {
            selected.divider=null; selected.guide=null; selected.replan();
        }
    }

    static void clear() {
        if (selected != null) selected.cancel();
        selected = null;
    }

    private void cancel() {
        if (pending != null) pending.cancel(true);
        pending = null; capture = null;
    }

    private void requestSurvey(boolean debounce) {
        // The last complete route stays on screen while the replacement is made.
        // Do not cancel a running capture for every individual fluid update.
        needsSurvey=true;
        if(!debounce) { dirtySince=-1; refreshAt=clock; return; }
        if(dirtySince<0) dirtySince=clock;
        refreshAt=Math.min(clock+30,dirtySince+160);
    }

    private void submit() {
        var snapshot=last; var virtual=divider;
        var drainage=snapshot.drainage().withRenewal(renewal);
        pending=WORKER.submit(()->{
            var ordered=new LinkedHashSet<>(DrainRoute.sample(snapshot.spots(),snapshot.eye(),snapshot.map().seed(),snapshot.map().water(),drainage.sources()));
            ordered.addAll(snapshot.spots());
            return DrainRoute.plan(snapshot.map(),List.copyOf(ordered),snapshot.heights(),virtual,drainage);
        });
    }

    private void replan() {
        // Trying a divider only changes the route, never the identity of the selected body.
        if(projected){ requestSurvey(false); return; }
        if(needsSurvey || capture!=null || last==null) return;
        if(pending!=null) pending.cancel(true);
        projected=false; clearExpected(); submit();
    }

    static boolean update(Minecraft mc) {
        clock++;
        if (selected != null && (mc.level != selected.level || mc.player == null || !mc.player.isAlive()
                || !SpongePlanner.SETTINGS.enabled)) clear();
        boolean active=SpongePlanner.active(mc);
        keyReady=(active || selected!=null) && SpongePlanner.usableKey(mc,SpongePlanner.areaKey);
        while (SpongePlanner.areaKey.consumeClick()) {
            if (mc.gui.screen()!=null || mc.player==null || mc.gui.hud.isHidden()) continue;
            if (!keyReady) { if (active || selected!=null) SpongePlanner.warnKey(mc); continue; }
            if (selected != null) {
                if ((active || selected.guide!=null) && mc.player.isShiftKeyDown()) {
                    if (selected.divider != null) { selected.divider = null; selected.guide=null; selected.replan(); }
                    else if (SpongePlanner.SETTINGS.showDivider && selected.display != null && selected.display.suggestion() != null) {
                        selected.divider = selected.display.suggestion(); selected.replan();
                    } else mc.player.sendSystemMessage(SpongePlanner.text("area.no_divider"));
                } else clear();
            } else if (active) {
                var seed = aimAtWater(mc);
                if (seed != null) { used = true; selected = new AreaPlanner(mc.level,seed); }
                else mc.player.sendSystemMessage(SpongePlanner.text("area.aim_water"));
            }
        }
        if (selected==null) {
            selectHint=active && SpongePlanner.SETTINGS.showLabel;
            return false;
        }
        selectHint=false; hintLevel=null;
        selected.unavailable=!selected.hasLoadedSurveyChunk();
        selected.visible=active && !selected.unavailable;
        if (!selected.visible) {
            // Hiding the HUD or switching tools pauses work, not the survey. Block updates
            // are still queued and checked when a dry sponge is held again.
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
        // A long survey can extend far beyond the original seed. Pause only if
        // none of its previously observed chunks are currently available.
        if(VisibleWater.chunkLoaded(level,anchor))return true;
        for(var c:surveyChunks)if(level.getChunkSource().hasChunk(c.x(),c.z()))return true;
        return false;
    }

    private boolean canBuildGuide(Minecraft mc) {
        if (divider==null || mc.gui.screen()!=null || mc.gui.hud.isHidden() || SpongePlanner.SETTINGS.opacity<=0
                || mc.getCameraEntity()!=mc.player || mc.player.isSpectator() || !mc.player.mayBuild()) return false;
        var held=mc.player.getMainHandItem();
        if (held.isEmpty()) held=mc.player.getOffhandItem();
        return held.getItem() instanceof BlockItem && !held.is(Items.WET_SPONGE) && !held.is(Items.SPONGE);
    }

    private void measureWall(Minecraft mc) {
        var open=new LinkedHashSet<BlockPos>(); int unseen=0;
        var eye=mc.player.getEyePosition();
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
            // Water in the last loaded chunk is still selectable; don't raycast into the missing one.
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
        // A material change journal is not a new scan. First sample only changed,
        // visible cells; then match a confirmed wet sponge against the pinned step.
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
        // Let the server's block/section packets coalesce before deciding an edit was
        // unexpected. A dry client-predicted sponge isn't a confirmed placement.
        if(!deltas.isEmpty() && (clock>=deltaAt+7||clock>=deltaStart+24)) {
            boolean dirty=false;
            for(var entry:deltas.entrySet()) {
                var p=entry.getKey();var d=entry.getValue();
                if(d.after().sameMaterial(d.before()))continue;
                // Changes already incorporated by the in-progress survey do not
                // invalidate its snapshot. A not-yet-read cell will use the latest
                // visible observation when it is reached.
                if(capture!=null) {
                    var sampled=capture.visible.sampled(p);
                    if(sampled==null||d.after().sameMaterial(sampled))continue;
                } else if(pending!=null&&last!=null&&d.after().sameMaterial(last.observed().get(p)))continue;
                if(!accept(p,d)) {
                    dirty=true;
                    if(Boolean.getBoolean("sponge.traceRoute"))System.out.println("SPONGE DIRTY "+clock+" "+p+" "+(d.before()==null?"unknown":d.before().state())+" -> "+d.after().state()+" dry="+expectedDry.contains(p)+" refill="+allowedRefill.contains(p)+" renewal="+allowedRenewal.contains(p)+" original="+memory.contains(p));
                }
            }
            deltas.clear();deltaStart=-1;
            if(dirty) requestSurvey(true);
        }
        verifySettled(mc);
        if (pending != null && pending.isDone()) {
            try {
                display = pending.get(); projected=false; clearExpected();
                // A virtual divider isn't a new body of water. Maintain the actual survey,
                // including the other side until a real solid partition separates it.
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
                // The old states are previous observations, not the current contents of a
                // hidden block. Mark this forecast partial even when only a boundary is old.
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

    private final Set<BlockPos> confirmedSponges=new HashSet<>();
    private void clearExpected() {
        expectedDry.clear();allowedRefill.clear();allowedRenewal.clear();confirmedSponges.clear();
        settleUntil=0;verifyAt=0;
    }

    private void consumePlacement() {
        if(display==null || display.modeled()!=null || display.steps().isEmpty() || needsSurvey || capture!=null || pending!=null)return;
        var step=display.steps().getFirst();var pos=step.spot().pos();
        var delta=deltas.get(pos);
        if(delta==null || !delta.after().state().is(net.minecraft.world.level.block.Blocks.WET_SPONGE)
                || delta.before()!=null && delta.before().state().is(net.minecraft.world.level.block.Blocks.WET_SPONGE))return;
        confirmedSponges.add(pos);
        var dry=new HashSet<>(step.drain().absorbed());dry.add(pos);dry.addAll(step.settling());
        expectedDry.addAll(dry);
        allowedRefill.removeAll(dry);allowedRenewal.removeAll(dry);
        allowedRefill.addAll(step.refillCells());allowedRenewal.addAll(step.renewedCells());
        expectedDry.removeAll(allowedRefill);expectedDry.removeAll(allowedRenewal);
        settleUntil=clock+240; verifyAt=settleUntil;
        display=DrainRoute.advance(display,last==null?Map.of():last.heights());
        projected=true;
    }

    private boolean accept(BlockPos p,Delta d) {
        var before=d.before();var after=d.after();
        if(confirmedSponges.contains(p) && after.state().is(net.minecraft.world.level.block.Blocks.WET_SPONGE)) return true;
        if(before==null || !after.fluidChange(before))return false;
        // A flowing level changing strength by itself does not change the selected
        // body or its source count. No reranking for routine water animation/ticks.
        if(before.cell().absorbable() && after.cell().absorbable()
                && before.drainage().source()==after.drainage().source() && before.cell()==after.cell()) return true;
        if(!projected)return false;
        if(expectedDry.contains(p) || allowedRefill.contains(p) || allowedRenewal.contains(p)) {
            // An already forecast refill cell may turn back into a source on a
            // renewal-enabled world, particularly when an earlier risky step has
            // refilled before the next manual click. The estimate is provisional.
            if(after.drainage().source() && !allowedRenewal.contains(p)
                    && !(renewal && allowedRefill.contains(p)))return false;
            if(after.cell().absorbable() && !allowedRefill.contains(p) && !allowedRenewal.contains(p)) {
                // A predicted dry cell may carry weaker flow while decay completes.
                return !after.drainage().source();
            }
            return true;
        }
        // Flow levels can spread through previously wet cells before disappearing.
        // New sources, new wet frontier cells and manual terrain edits are not part
        // of a completed step and must trigger fresh planning.
        return memory.contains(p) && before.cell().absorbable() && !before.drainage().source()
                && !after.drainage().source();
    }

    private void verifySettled(Minecraft mc) {
        if(!projected || clock<verifyAt || clock<settleUntil || needsSurvey || capture!=null || pending!=null)return;
        if(expectedDry.isEmpty() && (display!=null&&!display.steps().isEmpty() || allowedRefill.isEmpty() && allowedRenewal.isEmpty()))return;
        var eye=mc.player.getEyePosition();int work=0;long until=System.nanoTime()+1_200_000;
        // Inspect only the predicted effect cells; do not rediscover the pool.
        // Keep unknown/occluded cells provisional rather than reading hidden state.
        var candidates=new LinkedHashSet<>(expectedDry);
        if(display!=null && display.steps().isEmpty()) { candidates.addAll(allowedRefill);candidates.addAll(allowedRenewal); }
        for(var p:candidates) {
            if(work++>=96||System.nanoTime()>until)break;
            if(!VisibleWater.chunkLoaded(level,p)||!VisibleWater.canSee(level,mc.player,eye,p)) {
                // Rotate unseen endpoints to the back so they cannot starve visible ones.
                if(expectedDry.remove(p))expectedDry.add(p);
                if(allowedRefill.remove(p))allowedRefill.add(p);
                if(allowedRenewal.remove(p))allowedRenewal.add(p);
                continue;
            }
            var state=level.getBlockState(p);
            if(VisibleWater.classify(state).absorbable()) {if(Boolean.getBoolean("sponge.traceRoute"))System.out.println("SPONGE DIVERGED "+clock+" "+p+" "+state);requestSurvey(true);return;}
            expectedDry.remove(p);allowedRefill.remove(p);allowedRenewal.remove(p);
        }
        verifyAt=clock+12;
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
            long until = System.nanoTime()+2_300_000;
            int left = 192;
            while (survey.result() == null && left > 0 && System.nanoTime() < until) {
                left -= survey.advance(Math.min(left,4));
            }
            if (survey.result() == null) return false;
            if (checks == null) {
                var map = survey.result();
                // Wet origins span the whole pocket. Dry neighbors matter for waterlogged cells
                // and for a player who can reach the rim but not the water itself.
                var test = new LinkedHashSet<>(map.water());
                // The sparse elevated feeder deserves its neighbouring support spots even
                // when far from the camera. Dense source pools already offer wet origins.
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
                    if(candidate!=null) {
                        var support=visible.wasRemembered(candidate.support())?visible.observation(candidate.support()):visible.observeSupport(candidate.support());
                        // The support ray is live, but do not mix it with an older shape if
                        // a state transition happened since that block was first sampled.
                        if(support!=null && support.state()==mc.level.getBlockState(candidate.support())
                                && origin.state()==mc.level.getBlockState(p)) {
                            valid.put(p,new VerifiedSpot(candidate,origin,support)); continue;
                        }
                    }
                }
                // A verified original placement remains part of the survey when no longer
                // visible from this angle, provided neither its origin nor support changed.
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

    /** A visible, known support face may be approached later. It does not have
     * to be on the initial camera ray or already within interaction range. */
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
        // Test a real ray to a support face. A reachable empty cell alone is not a legal click.
        for (Direction side : SIDES) {
            var support = p.relative(side);
            var toward = side.getOpposite();
            if (!VisibleWater.chunkLoaded(mc.level,support)) continue;
            var shape = mc.level.getBlockState(support).getShape(mc.level,support,CollisionContext.of(mc.player));
            if (shape.isEmpty()) continue;
            var boxes=shape.toAabbs();
            // The top of a bottom slab is half a block below a full cube's top face.
            // Test real outline faces, then ask vanilla which block that click would place.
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
        if (!(mc.hitResult instanceof BlockHitResult h) || h.getType()!=HitResult.Type.BLOCK
                || !next.equals(SpongePlanner.placement(mc,h,true))) return Aim.AWAY;
        return SpongeClick.shouldSneak(mc,h.getBlockPos()) ? Aim.SNEAK : Aim.READY;
    }
    static boolean aimingAtNext(Minecraft mc,BlockPos next) { return aimStatus(mc,next)==Aim.READY; }
}
