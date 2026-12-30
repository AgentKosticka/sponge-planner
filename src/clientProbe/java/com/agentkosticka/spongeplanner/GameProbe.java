package com.agentkosticka.spongeplanner;

import me.shedaniel.clothconfig2.gui.AbstractConfigScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** A separate mod, run only in a new disposable integrated world, never on a remote server. */
public final class GameProbe implements ClientModInitializer {
    static int marks, waterMarks, observedAlpha;
    public static boolean countsVisible, areaHintVisible;
    public static String areaSpongeLabel;
    public static String aimHint;
    Object lastObstructedScan;
    int freshScans;
    boolean restoring;
    volatile BlockState original;
    final SettlementGameProbe settlement=Boolean.getBoolean("sponge.settlementProbe")?new SettlementGameProbe():null;
    final CapGameProbe cap=Boolean.getBoolean("sponge.capProbe")?new CapGameProbe():null;
    final AreaGameProbe area = Boolean.getBoolean("sponge.areaProbe") ? new AreaGameProbe() : null;
    final DrainageGameProbe drainage=Boolean.getBoolean("sponge.drainageProbe")?new DrainageGameProbe():null;
    final RouteGameProbe route=Boolean.getBoolean("sponge.routeProbe")?new RouteGameProbe():null;
    final HudEditorGameProbe hudEditor=Boolean.getBoolean("sponge.hudProbe")?new HudEditorGameProbe():null;
    boolean started, hintWithoutTarget;
    int skyHintTicks;
    int tick, hidden, handPhase, settledPasses;
    BlockPos winner;
    SpongeSearch.Plan lastPlan;
    volatile BlockPos focus;
    volatile Throwable error;
    volatile boolean checked, offhandPlaced;

    public static void mark(int color) {
        if ((color & 0xffffff) == 0xffda63) { marks++; observedAlpha = color >>> 24; }
        if ((color & 0xffffff) == 0x74c9f8 || (color & 0xffffff) == 0xf19150) waterMarks++;
    }

    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }

    public void onInitializeClient() { ClientTickEvents.END_CLIENT_TICK.register(this::run); }

    private void run(Minecraft mc) {
        if(hudEditor!=null) { hudEditor.update(mc); return; }
        if (!started && mc.gui.screen() instanceof TitleScreen && mc.gui.overlay() == null) {
            started = true;
            var parent = mc.gui.screen();
            var menu = (AbstractConfigScreen) new Menu().getModConfigScreenFactory().create(parent);
            mc.gui.setScreen(menu);
            var categories = menu.getCategorizedEntries();
            require(categories.size() == 3 && categories.containsKey(SpongePlanner.text("area.tab")) && categories.containsKey(SpongePlanner.text("general"))
                    && categories.containsKey(SpongePlanner.text("overlay")), "missing menu categories");
            var opacity = categories.get(SpongePlanner.text("overlay")).stream()
                    .filter(entry -> entry.getFieldName().equals(SpongePlanner.text("opacity"))).findFirst().orElseThrow();
            ((me.shedaniel.clothconfig2.gui.entries.IntegerSliderEntry)opacity).setValue(65);
            menu.saveAll(true);
            require(PreviewSettings.load(SpongePlanner.FILE).opacity == 65, "opacity slider did not persist");
            mc.gui.setScreen(parent);
            String name = "sponge-fixtures-" + System.currentTimeMillis();
            mc.createWorldOpenFlows().createFreshLevel(name, new LevelSettings(name, GameType.CREATIVE,
                    new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(42L, false, false), access -> access.lookupOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), parent);
        }
        if (error != null) throw new AssertionError("Integrated fixture failed", error);
        if (!started || mc.player == null || mc.level == null || mc.gui.screen() != null) return;
        var server = mc.getSingleplayerServer();
        require(server != null, "probe may run only in its own integrated world");
        if(settlement!=null){settlement.update(mc);return;}
        if(cap!=null){cap.update(mc);return;}
        if(drainage!=null) { drainage.update(mc); return; }
        if(route!=null) { route.update(mc); return; }
        if (area != null) { area.update(mc); return; }
        tick++;
        if (tick == 30) {
            var id = mc.player.getUUID();
            server.execute(() -> {
                try {
                    var sp = server.getPlayerList().getPlayer(id);
                    var level = sp.level();
                    var o = sp.blockPosition();
                    fixture(level, o.east(32).above(18), 0);
                    fixture(level, o.east(32).above(36), 1);
                    fixture(level, o.east(32).above(54), 2);
                    fixture(level, o.east(32).above(72), 3);
                    // Aim at the rim: the placed cell above it is dry and a later ray hits the pool.
                    var a = o.offset(0, -1, 1);
                    for (int x = 0; x <= 4; x++) for (int z = -3; z <= 4; z++) {
                        var cell = a.offset(x, 0, z);
                        level.setBlock(cell.below(), Blocks.STONE.defaultBlockState(), 2);
                        level.setBlock(cell, (x == 0 || x == 4 || z == -3 || z == 4
                                ? Blocks.STONE : Blocks.WATER).defaultBlockState(), 2);
                    }
                    sp.getInventory().setItem(0, new ItemStack(Items.SPONGE, 1));
                    sp.getInventory().setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, new ItemStack(Items.WATER_BUCKET));
                    sp.inventoryMenu.broadcastChanges();
                    focus = a;
                } catch (Throwable t) { error = t; }
            });
        }
        if (focus == null) { require(tick < 180, "world setup did not finish"); return; }
        if(!hintWithoutTarget && mc.player.getMainHandItem().is(Items.SPONGE)) {
            mc.player.setXRot(-90);
            if(++skyHintTicks<=3) { areaHintVisible=false; return; }
            if(!areaHintVisible) { require(skyHintTicks<50,"survey key missing while looking into sky"); return; }
            require(!AreaPlanner.selected() && SpongePlanner.current()==null,"sky fixture unexpectedly had a sponge forecast");
            hintWithoutTarget=true;
            System.out.println("SPONGE HUD PASS: bound survey shortcut visible with no water or block target");
            return;
        }
        Vec3 aim = Vec3.atCenterOf(focus).add(0, .499, 0).subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-aim.x, aim.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(aim.y, Math.hypot(aim.x, aim.z))));
        var result = SpongePlanner.current();
        if (hidden == 0 && result != null && result.absorbed().size() > 0 && marks > 0 && waterMarks > 0
                && !result.placement().equals(focus.above())) {
            if (winner == null) winner = result.placement();
            // Count new, completed snapshots, not ticks displaying the same snapshot.
            if (result != lastPlan && winner.equals(result.placement())) { settledPasses++; lastPlan = result; }
        }
        if (hidden == 0 && winner != null) {
            require(result != null && result.placement().equals(winner), "marker jumped during steady aim: " + result);
        }
        if (hidden == 0 && settledPasses >= 4) {
            System.out.printf("SPONGE STEADY PASS: %s preserved across %d comparisons%n", winner, settledPasses);
            require(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult currentHit && currentHit.getBlockPos().equals(focus), "test crosshair missed the rim");
            hidden = tick;
            require(observedAlpha == 65 * 255 / 100, "renderer ignored opacity from Cloth");
            require(SpongePlanner.suggestingNearby() && "Better placement found".equals(aimHint) && countsVisible,
                    "nearby recommendation must show its neutral label and drain count: " + aimHint);
            net.minecraft.client.Screenshot.grab(mc, false);
            System.out.printf("SPONGE RENDER PASS: %d water cells, %d placement and %d water draws, '%s'%n", result.absorbed().size(), marks, waterMarks, aimHint);
            var id = mc.player.getUUID();
            server.execute(() -> {
                try {
                    var p = server.getPlayerList().getPlayer(id);
                    original = p.level().getBlockState(winner);
                    p.level().setBlockAndUpdate(winner, Blocks.STONE.defaultBlockState());
                } catch (Throwable t) { error = t; }
            });
        }
        if (hidden > 0 && !restoring && original != null && mc.level.getBlockState(winner).is(Blocks.STONE)) {
            try {
                var field = SpongePlanner.class.getDeclaredField("session");
                field.setAccessible(true);
                Object scan = field.get(null);
                if (scan != null && scan != lastObstructedScan) {
                    var candidates = scan.getClass().getDeclaredField("candidates");
                    candidates.setAccessible(true);
                    if (!((java.util.List<?>)candidates.get(scan)).contains(winner)) {
                        require(result == null || !result.placement().equals(winner), "occupied alternate still recommended");
                        lastObstructedScan = scan;
                        freshScans++;
                    }
                }
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        if (!restoring && freshScans >= 2) {
            restoring = true;
            System.out.println("SPONGE CUTOVER PASS: an occupied recommendation disappeared on the first new search");
            var id = mc.player.getUUID();
            server.execute(() -> {
                try {
                    var p = server.getPlayerList().getPlayer(id);
                    p.level().setBlockAndUpdate(winner, original);
                    require(p.level().getFluidState(focus.east()).is(FluidTags.WATER), "preview changed real pool");
                    require(p.getMainHandItem().is(Items.SPONGE), "preview consumed the held sponge");
                    p.getInventory().setItem(0, new ItemStack(Items.WATER_BUCKET));
                    p.getInventory().setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, new ItemStack(Items.SPONGE));
                    p.inventoryMenu.broadcastChanges();
                    checked = true;
                } catch (Throwable t) { error = t; }
            });
        }
        if (hidden > 0 && tick > hidden + 8 && checked && handPhase == 0 && mc.player.getMainHandItem().is(Items.WATER_BUCKET)) {
            require(SpongePlanner.current() == null, "offhand sponge obscured the main-hand bucket preview");
            handPhase = 1;
            var id = mc.player.getUUID();
            server.execute(() -> {
                var p = server.getPlayerList().getPlayer(id);
                p.getInventory().setItem(0, new ItemStack(Items.STONE));
                p.inventoryMenu.broadcastChanges();
            });
        }
        if (handPhase == 1 && mc.player.getMainHandItem().is(Items.STONE)) {
            require(result == null, "offhand sponge previewed despite main-hand block");
            handPhase = 2;
            var id = mc.player.getUUID();
            server.execute(() -> {
                var p = server.getPlayerList().getPlayer(id);
                p.getInventory().setItem(0, ItemStack.EMPTY);
                p.inventoryMenu.broadcastChanges();
            });
        }
        if (handPhase == 2 && mc.player.getMainHandItem().isEmpty() && result != null && !result.absorbed().isEmpty()) {
            require(mc.player.getOffhandItem().is(Items.SPONGE), "offhand setup changed");
            handPhase = 3;
            var id = mc.player.getUUID();
            server.execute(() -> {
                var p = server.getPlayerList().getPlayer(id);
                p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                p.inventoryMenu.broadcastChanges();
            });
        }
        if (handPhase == 3 && mc.player.getMainHandItem().is(Items.IRON_PICKAXE)) {
            require(SpongePlanner.active(mc) && result != null, "stock pickaxe blocked the offhand sponge preview");
            handPhase = 4;
            var id = mc.player.getUUID();
            server.execute(() -> {
                var level = server.getPlayerList().getPlayer(id).level();
                for (int x = 1; x <= 3; x++) for (int z = -2; z <= 3; z++)
                    level.setBlock(focus.offset(x,0,z), Blocks.AIR.defaultBlockState(), 2);
            });
        }
        if (handPhase == 4 && !mc.level.getFluidState(focus.east()).is(FluidTags.WATER)
                && result != null && result.absorbed().isEmpty()) {
            System.out.println("SPONGE REFRESH PASS: a drained pool clears the estimate without changing aim");
            handPhase = 5;
            net.minecraft.client.KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyUse.saveString()));
        }
        if (handPhase == 5 && !offhandPlaced && mc.level.getBlockState(focus.above()).is(Blocks.SPONGE)) {
            var id = mc.player.getUUID();
            // Client placement is speculative. Wait for the integrated server to receive the use.
            server.execute(() -> {
                var p = server.getPlayerList().getPlayer(id);
                if (!offhandPlaced && p.level().getBlockState(focus.above()).is(Blocks.SPONGE)) {
                    offhandPlaced = true;
                    p.getInventory().setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, ItemStack.EMPTY);
                    p.inventoryMenu.broadcastChanges();
                }
            });
        }
        if (handPhase == 5 && offhandPlaced && mc.player.getOffhandItem().isEmpty() && result == null) {
            handPhase = 6;
            System.out.println("SPONGE HANDS PASS: sponge, water bucket, building block, offhand alone, actual offhand placement with pickaxe and empty hands");
            System.out.println("SPONGE PROBE PASS: vanilla cell parity, Cloth menu, real preview, unchanged pool and empty-hand cleanup");
            mc.stop();
        }
        require(tick < 500, "probe timed out in hand phase " + handPhase + ", current target " + (result == null ? null : result.placement()) + ", sampled wet count " + (result == null ? 0 : result.absorbed().size()));
    }

    private static void fixture(ServerLevel level, BlockPos o, int type) {
        Map<BlockPos, BlockState> wet = new HashMap<>();
        if (type == 0) {
            for (int x = 1; x <= 8; x++) wet.put(o.east(x), Blocks.WATER.defaultBlockState());
            wet.put(o.west().above(), Blocks.WATER.defaultBlockState());
        } else if (type == 1) {
            for (int x = -4; x <= 4; x++) for (int y = -4; y <= 4; y++) for (int z = -4; z <= 4; z++)
                if (x != 0 || y != 0 || z != 0) wet.put(o.offset(x,y,z), Blocks.WATER.defaultBlockState());
        } else if (type == 3) {
            wet.put(o.east(), Blocks.WATER.defaultBlockState());
            for (int x = 2; x <= 7; x++) for (int y = -4; y <= 4; y++) for (int z = -4; z <= 4; z++)
                wet.put(o.offset(x,y,z), Blocks.WATER.defaultBlockState());
        } else {
            wet.put(o.east(), Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
            wet.put(o.east(2), Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 4));
            wet.put(o.east(3), Blocks.SEAGRASS.defaultBlockState());
            for (var p : wet.keySet()) level.setBlock(p.below(), Blocks.STONE.defaultBlockState(), 2);
        }
        wet.forEach((p,s) -> level.setBlock(p,s,2));
        require(wet.keySet().stream().allMatch(p -> level.getFluidState(p).is(FluidTags.WATER)), "fixture missing water before placement");
        var probe = new SpongeSearch(o, p -> VisibleWater.classify(level.getBlockState(p)));
        while (probe.result() == null) probe.advance(32);
        var predicted = new HashSet<>(probe.result().absorbed());
        // Vanilla is the oracle; look at the real post-placement states before fluid ticks refill them.
        level.setBlockAndUpdate(o, Blocks.SPONGE.defaultBlockState());
        var drained = new HashSet<BlockPos>();
        for (var p : wet.keySet()) if (!level.getFluidState(p).is(FluidTags.WATER)) drained.add(p);
        require(level.getBlockState(o).is(Blocks.WET_SPONGE), "sponge did not absorb");
        require(predicted.equals(drained), "fixture " + type + " prediction " + predicted.size() + " vs actual " + drained.size());
        require(drained.size() == (type == 0 ? 6 : type == 1 ? 112 : type == 3 ? 64 : 3), "wrong fixture size");
        System.out.printf("SPONGE VANILLA PASS: fixture %d, %d exact cell positions%n", type, drained.size());
    }
}
