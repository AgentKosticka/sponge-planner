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
    private Vec3 eye;
    private Capture capture;
    private Future<DrainRoute.Result> pending;
    private DrainRoute.Result display;
    private DrainRoute.Divider divider;
    private int refreshAt;
    private WallGuide guide;
    record WallGuide(Set<BlockPos> unfinished, int unseen) {}
    static WallGuide construction() { return selected==null?null:selected.guide; }
    private Snapshot last;
    private record Snapshot(WaterSurvey.MapView map,List<DrainRoute.Spot> spots,Map<BlockPos,Float> heights,DrainRoute.Divider divider) {}

    private AreaPlanner(ClientLevel level, BlockPos anchor) {
        this.level = level; this.anchor = anchor.immutable(); memory.add(this.anchor);
    }

    static boolean selected() { return selected != null; }
    static DrainRoute.Result result() { return selected == null ? null : selected.display; }
    static boolean hasDivider() { return selected != null && selected.divider != null; }

    static void invalidate() {
        if (selected == null) return;
        selected.cancel(); selected.display = null; selected.eye = null; selected.refreshAt = clock;
    }

    static void settingsChanged() {
        hintLevel=null;
        if(!SpongePlanner.SETTINGS.enabled) { clear(); return; }
        if(selected==null) return;
        if(!SpongePlanner.SETTINGS.showDivider) selected.divider=null;
        selected.guide=null; invalidate();
    }

    static void clear() {
        if (selected != null) selected.cancel();
        selected = null;
    }

    private void cancel() {
        if (pending != null) pending.cancel(true);
        pending = null; capture = null;
    }

    static boolean update(Minecraft mc) {
        clock++;
        if (selected != null && (mc.level != selected.level || mc.player == null || !mc.player.isAlive()
                || !SpongePlanner.SETTINGS.enabled || mc.player.distanceToSqr(Vec3.atCenterOf(selected.anchor)) > 32*32)) clear();
        boolean active=SpongePlanner.active(mc);
        keyReady=(active || selected!=null) && SpongePlanner.usableKey(mc,SpongePlanner.areaKey);
        while (SpongePlanner.areaKey.consumeClick()) {
            if (mc.gui.screen()!=null || mc.player==null || mc.gui.hud.isHidden()) continue;
            if (!keyReady) { if (active || selected!=null) SpongePlanner.warnKey(mc); continue; }
            if (selected != null) {
                if ((active || selected.guide!=null) && mc.player.isShiftKeyDown()) {
                    if (selected.divider != null) { selected.divider = null; invalidate(); }
                    else if (SpongePlanner.SETTINGS.showDivider && selected.display != null && selected.display.suggestion() != null) {
                        selected.divider = selected.display.suggestion(); invalidate();
                    } else mc.player.sendSystemMessage(SpongePlanner.text("area.no_divider"));
                } else clear();
            } else if (active) {
                var seed = aimAtWater(mc);
                if (seed != null) { used = true; selected = new AreaPlanner(mc.level,seed); }
                else mc.player.sendSystemMessage(SpongePlanner.text("area.aim_water"));
            }
        }
        if (selected==null) {
            if (!active || used || !keyReady || !SpongePlanner.SETTINGS.showLabel) { selectHint=false; hintLevel=null; }
            else if (mc.level!=hintLevel || clock>=checkHintAt) {
                // The long survey ray can find water outside normal placement range. Only
                // sample it while the initial hint can actually be displayed.
                hintLevel=mc.level; checkHintAt=clock+5; selectHint=aimAtWater(mc)!=null;
            }
            return false;
        }
        selectHint=false; hintLevel=null;
        if (!active) {
            // Keep the actual wall guide visible while the player is holding building blocks.
            // No placement candidates or sponge actions are needed in this mode.
            if (selected.canBuildGuide(mc)) {
                if (selected.pending!=null || selected.capture!=null) selected.cancel();
                selected.display=null; selected.last=null;
                selected.eye=null; selected.refreshAt=clock;
                if (selected.guide==null || clock%3==0) selected.measureWall(mc);
                return true;
            }
            selected.guide=null;
            if (selected.eye != null || selected.capture != null || selected.pending!=null || selected.display!=null) invalidate();
            return false;
        }
        if (selected.guide!=null) { selected.guide=null; invalidate(); }
        selected.advance(mc);
        return true;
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
            if (!mc.level.hasChunkAt(p) || !VisibleWater.canSee(mc.level,mc.player,eye,p)) { unseen++; continue; }
            var state=mc.level.getBlockState(p);
            if (!state.getFluidState().isEmpty() || !state.isCollisionShapeFullBlock(mc.level,p)) open.add(p);
        }
        guide=new WallGuide(Set.copyOf(open),unseen);
    }

    private static BlockPos aimAtWater(Minecraft mc) {
        Vec3 start = mc.player.getEyePosition(), end = start.add(mc.player.getViewVector(1).scale(16));
        if (!VisibleWater.loaded(mc.level,start,end)) {
            // Water in the last loaded chunk is still selectable; don't raycast into the missing one.
            double low=0, high=1;
            for (int i=0;i<9;i++) {
                double mid=(low+high)*.5;
                if (VisibleWater.loaded(mc.level,start,start.lerp(end,mid))) low=mid; else high=mid;
            }
            if (low==0) return null;
            end=start.lerp(end,low);
        }
        var hit = mc.level.clip(new ClipContext(start,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,mc.player));
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        for (BlockPos p : List.of(hit.getBlockPos(),hit.getBlockPos().relative(hit.getDirection()))) {
            if (mc.level.hasChunkAt(p) && VisibleWater.canSee(mc.level,mc.player,start,p)
                    && VisibleWater.classify(mc.level.getBlockState(p)).absorbable()) return p.immutable();
        }
        return null;
    }

    private void advance(Minecraft mc) {
        Vec3 now = mc.player.getEyePosition();
        // A half-block includes the ordinary drop in eye height while crouching. Keep the
        // latest surveyed wall usable while its replacement is computed. Constant swimming
        // must not restart a sliced scan on every movement tick.
        if (eye == null) { eye = now; refreshAt = clock; }
        else if (eye.distanceToSqr(now) > 16) { invalidate(); eye = now; }
        else if (eye.distanceToSqr(now) > .25 && capture == null && pending == null) refreshAt = clock;
        // An occupied marker must disappear on the tick we observe the changed block, not after a full survey.
        if (display != null && !display.steps().isEmpty()) {
            var next = display.steps().getFirst().spot();
            if (!mc.level.hasChunkAt(next.pos()) || !mc.level.getBlockState(next.pos()).canBeReplaced()
                    || !mc.level.hasChunkAt(next.support()) || mc.level.getBlockState(next.support()).isAir()) {
                invalidate(); eye = now;
            }
        }
        if (pending != null && pending.isDone()) {
            try {
                display = pending.get();
                // Once the real wall divides the pool, the ordinary survey already describes the seed side.
                if (divider != null && display.modeled() == null) divider = null;
                // Keep dry passage cells: one sponge can leave two distant pools belonging
                // to the same job. A solid new partition is not a passage. Choosing a trial
                // divider deliberately narrows the job to its seed side.
                var old=new ArrayList<>(memory);
                memory.clear();
                if(!display.survey().sealed().contains(anchor)) memory.add(anchor);
                memory.addAll(display.pocket());
                if (display.modeled()==null) {
                    memory.addAll(display.survey().bridges());
                    memory.addAll(display.survey().unseenHistory());
                    // A wall that blocks the current view isn't evidence that remembered water is gone.
                    if (display.partial()) for (var p:old) {
                        if (memory.size()>=WaterSurvey.CAP*2) break;
                        if (!display.survey().sealed().contains(p)) memory.add(p);
                    }
                }

            } catch (CancellationException ignored) {
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); clear(); return;
            } catch (ExecutionException e) {
                org.slf4j.LoggerFactory.getLogger("sponge-planner").error("Could not plan this water area",e.getCause());
                clear(); return;
            }
            pending = null; refreshAt = clock + 18;
        }
        if (pending != null || clock < refreshAt) return;
        if (capture == null) {
            eye = now;
            var seeds = new ArrayList<>(memory);
            seeds.sort(Comparator.comparingDouble(anchor::distSqr));
            capture = new Capture(mc,anchor,seeds,eye);
        }
        if (capture.advance(mc)) {
            var map = capture.survey.result();
            var candidates = capture.spots();
            Map<BlockPos,Float> heights = Map.copyOf(capture.visible.heights());
            var snapshot = new Snapshot(map,candidates,heights,divider);
            capture = null;
            if (display != null && snapshot.equals(last)) { refreshAt = clock + 18; return; }
            last = snapshot;
            pending = WORKER.submit(() -> DrainRoute.plan(map,candidates,heights,snapshot.divider));
        }
    }

    private static final class Capture {
        final VisibleWater visible;
        final WaterSurvey survey;
        final Vec3 eye;
        final ArrayList<DrainRoute.Spot> valid = new ArrayList<>();
        private Iterator<BlockPos> checks;
        Capture(Minecraft mc, BlockPos anchor, List<BlockPos> seeds, Vec3 eye) {
            this.eye = eye;
            visible = new VisibleWater(mc.level, mc.player, eye, true);
            survey = new WaterSurvey(anchor,SpongePlanner.SETTINGS.areaRadius,WaterSurvey.CAP,seeds,visible,visible::dryPassage);
        }

        boolean advance(Minecraft mc) {
            long until = System.nanoTime()+1_300_000;
            int left = 96;
            while (survey.result() == null && left > 0 && System.nanoTime() < until) {
                left -= survey.advance(Math.min(left,4));
            }
            if (survey.result() == null) return false;
            if (checks == null) {
                var map = survey.result();
                // Wet origins span the whole pocket. Dry neighbors matter for waterlogged cells
                // and for a player who can reach the rim but not the water itself.
                var test = new LinkedHashSet<>(map.water());
                for (BlockPos w : map.water()) if (map.cell(w) == SpongeSearch.Cell.WATERLOGGED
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
                if (mc.level.hasChunkAt(p) && mc.level.getBlockState(p).canBeReplaced()) {
                    var spot = spot(mc,eye,p);
                    if (spot != null) valid.add(spot);
                }
            }
            return !checks.hasNext();
        }

        List<DrainRoute.Spot> spots() {
            var m=survey.result();
            return DrainRoute.sample(valid,eye,m.seed(),m.water());
        }
    }

    private static DrainRoute.Spot spot(Minecraft mc, Vec3 eye, BlockPos p) {
        // Test a real ray to a support face. A reachable empty cell alone is not a legal click.
        for (Direction side : SIDES) {
            var support = p.relative(side);
            var toward = side.getOpposite();
            if (!mc.level.hasChunkAt(support)) continue;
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
