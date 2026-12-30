package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

public final class SpongePlanner implements ClientModInitializer {
    static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("sponge-planner.json");
    static final PreviewSettings SETTINGS = PreviewSettings.load(FILE);
    static KeyMapping toggle, areaKey;
    private static Session session;
    private static SpongeSearch.Plan display;
    private static long tick, keyWarning=-200;
    private static final int TICK_BUDGET = 160;
    private static final double MAX_REACH = 8.0;
    private static final int[][] SAMPLES = {{-1,0},{1,0},{0,-1},{0,1},{-1,-1},{1,-1},{-1,1},{1,1}};

    public void onInitializeClient() {
        var group = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("sponge-planner", "main"));
        toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sponge-planner.toggle", InputConstants.UNKNOWN.getValue(), group));
        areaKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sponge-planner.area", InputConstants.KEY_J, group));
        ClientTickEvents.END_CLIENT_TICK.register(SpongePlanner::update);
        ClientChunkEvents.CHUNK_LOAD.register((level,chunk)->AreaPlanner.chunkLoaded(level,chunk.getPos().x(),chunk.getPos().z()));
        ClientChunkEvents.CHUNK_UNLOAD.register((level,chunk)->AreaPlanner.chunkLoaded(level,chunk.getPos().x(),chunk.getPos().z()));
        HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath("sponge-planner", "forecast"), Overlay::hud);
    }

    public static void serverConfirmedBlock(BlockPos pos,net.minecraft.world.level.block.state.BlockState state) {
        var mc=Minecraft.getInstance();
        if(mc.isSameThread()&&mc.level!=null)AreaPlanner.serverBlock(mc.level,pos,state);
    }

    public static void observedBlockChanged(ClientLevel level,BlockPos pos) {
        var mc=Minecraft.getInstance();
        if(mc.isSameThread()) AreaPlanner.blockChanged(level,pos);
        else { var immutable=pos.immutable(); mc.execute(()->AreaPlanner.blockChanged(level,immutable)); }
    }

    static Component text(String key, Object... args) { return Component.translatable("sponge-planner." + key, args); }

    static void invalidate() { session = null; display = null; }
    static SpongeSearch.Plan current() { return display; }
    static boolean suggestingNearby() {
        return display != null && session != null && !display.placement().equals(session.aimed);
    }

    private static InteractionHand hand(Minecraft mc) {
        if (mc.player.getMainHandItem().is(Items.SPONGE)) return InteractionHand.MAIN_HAND;
        if (mc.player.getOffhandItem().is(Items.SPONGE) && passesMainHand(mc.player.getMainHandItem()))
            return InteractionHand.OFF_HAND;
        return null;
    }

    private static boolean passesMainHand(ItemStack held) {
        // A stock pickaxe passes right-clicks. Item subclasses and use components may consume them.
        return held.isEmpty() || held.is(ItemTags.PICKAXES) && held.getItem().getClass() == Item.class
                && !held.has(DataComponents.BLOCK_TRANSFORMER) && !held.has(DataComponents.CONSUMABLE)
                && !held.has(DataComponents.EQUIPPABLE) && !held.has(DataComponents.BLOCKS_ATTACKS)
                && !held.has(DataComponents.KINETIC_WEAPON);
    }

    static boolean active(Minecraft mc) {
        return SETTINGS.enabled && SETTINGS.opacity>0 && !mc.gui.hud.isHidden() && mc.level != null && mc.player != null && mc.player.isAlive()
                && mc.player.mayBuild() && !mc.player.isSpectator() && mc.gui.screen() == null
                && mc.getCameraEntity() == mc.player && hand(mc) != null;
    }

    static boolean usableKey(Minecraft mc,KeyMapping key) {
        if (key.isUnbound()) return false;
        for(var other:mc.options.keyMappings) if(other!=key && key.same(other)) return false;
        return true;
    }
    static void warnKey(Minecraft mc) {
        if (tick-keyWarning>=80) {
            keyWarning=tick;
            mc.player.sendSystemMessage(text("area.key_conflict"));
        }
    }

    private static void update(Minecraft mc) {
        tick++;
        while (toggle.consumeClick()) {
            if (mc.player == null || mc.gui.screen() != null || mc.gui.hud.isHidden()) continue;
            if (!usableKey(mc,toggle)) { warnKey(mc); continue; }
            SETTINGS.enabled = !SETTINGS.enabled;
            SETTINGS.save(FILE);
            mc.player.sendSystemMessage(text(SETTINGS.enabled ? "on" : "off"));
        }
        if (AreaPlanner.update(mc)) { invalidate(); return; }
        if (!active(mc) || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            invalidate();
            return;
        }
        var eye = mc.player.getEyePosition();
        var forward = mc.player.getViewVector(1).normalize();
        double reach = Math.min(MAX_REACH, mc.player.blockInteractionRange());
        if (reach <= 0 || hit.getLocation().distanceToSqr(eye) > reach * reach + 1e-5) {
            invalidate();
            return;
        }
        boolean changed = session == null || !session.matches(mc, hit, eye, forward);
        if (changed || session.done && tick - session.finished >= 6) {
            var aimed = placement(mc, hit, true);
            var candidates = candidates(mc, hit, aimed, eye, forward, reach);
            if (candidates.isEmpty()) { invalidate(); return; }
            if (changed || display != null && !candidates.contains(display.placement())) display = null;
            session = new Session(mc.level, hit.getBlockPos().immutable(), hit.getDirection(), eye, forward,
                    aimed, candidates, new VisibleWater(mc.level, mc.player, eye));
        }
        if (!session.done) {
            session.advance();
            // Do not replace last cycle's winner with the first candidate in a rescan.
            if (session.done || display == null) display = session.best;
        }
    }

    private static List<BlockPos> candidates(Minecraft mc, BlockHitResult hit, BlockPos aimed, Vec3 eye, Vec3 forward, double reach) {
        var found = new LinkedHashSet<BlockPos>();
        if (aimed != null) found.add(aimed);
        if (SETTINGS.compare) {
            Vec3 right = forward.cross(new Vec3(0, 1, 0));
            if (right.lengthSqr() < 1e-5) right = new Vec3(1, 0, 0);
            right = right.normalize();
            Vec3 up = right.cross(forward).normalize();
            double d = Math.max(.75, Math.sqrt(eye.distanceToSqr(hit.getLocation())));
            for (int[] offset : SAMPLES) {
                Vec3 end = eye.add(forward.scale(d).add(right.scale(1.05 * offset[0])).add(up.scale(1.05 * offset[1]))
                        .normalize().scale(reach));
                if (!VisibleWater.loaded(mc.level, eye, end)) continue;
                var neighbor = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
                if (neighbor.getType() == HitResult.Type.BLOCK) {
                    var spot = placement(mc, neighbor, true);
                    if (spot != null) found.add(spot);
                }
            }
        }
        return new ArrayList<>(found);
    }

    static BlockPos placement(Minecraft mc, BlockHitResult hit, boolean requireReach) {
        var hand = hand(mc);
        if (hand == null || !VisibleWater.chunkLoaded(mc.level,hit.getBlockPos()) || !VisibleWater.chunkLoaded(mc.level,hit.getBlockPos().relative(hit.getDirection()))) return null;
        var held=mc.player.getItemInHand(hand);
        if (hit.isWorldBorderHit() || mc.player.getCooldowns().isOnCooldown(held)
                || !mc.level.mayInteract(mc.player,hit.getBlockPos())
                || !mc.player.mayUseItemAt(hit.getBlockPos().relative(hit.getDirection()),hit.getDirection(),held)) return null;
        var ctx = new BlockPlaceContext(mc.player,hand,held,hit);
        var p = ctx.getClickedPos().immutable();
        if (mc.level.isOutsideBuildHeight(p) || !mc.level.getWorldBorder().isWithinBounds(p)
                || requireReach && !mc.player.isWithinBlockInteractionRange(p, 0) || !ctx.canPlace()
                || !mc.level.isUnobstructed(Blocks.SPONGE.defaultBlockState(), p, CollisionContext.placementContext(mc.player))) return null;
        return p;
    }

    private static final class Session {
        final ClientLevel level;
        final BlockPos hit, aimed;
        final Direction face;
        final Vec3 eye, forward;
        final List<BlockPos> candidates;
        final VisibleWater water;
        int next;
        SpongeSearch search;
        SpongeSearch.Plan best;
        long finished;
        boolean done;

        Session(ClientLevel level, BlockPos hit, Direction face, Vec3 eye, Vec3 forward, BlockPos aimed, List<BlockPos> candidates, VisibleWater water) {
            this.level = level; this.hit = hit; this.face = face; this.eye = eye; this.forward = forward;
            this.aimed = aimed; this.candidates = candidates; this.water = water;
        }

        boolean matches(Minecraft mc, BlockHitResult actual, Vec3 newEye, Vec3 newForward) {
            return level == mc.level && hit.equals(actual.getBlockPos()) && face == actual.getDirection()
                    && eye.distanceToSqr(newEye) < .0625 && forward.dot(newForward) > .997;
        }

        void advance() {
            int left = TICK_BUDGET;
            long deadline = System.nanoTime() + 2_000_000;
            do {
                if (search == null) search = new SpongeSearch(candidates.get(next), water);
                left -= search.advance(Math.min(left, 12));
                if (search.result() != null) {
                    if (search.result().beats(best)) best = search.result();
                    search = null;
                    if (++next == candidates.size()) {
                        done = true; finished = tick; break;
                    }
                }
            } while (left > 0 && System.nanoTime() < deadline);
        }
    }
}
