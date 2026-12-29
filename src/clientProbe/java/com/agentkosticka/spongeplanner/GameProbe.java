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
    boolean started;
    int tick, hidden, handPhase;
    volatile BlockPos focus;
    volatile Throwable error;
    volatile boolean checked;

    public static void mark(int color) {
        if ((color & 0xffffff) == 0xffda63) { marks++; observedAlpha = color >>> 24; }
        if ((color & 0xffffff) == 0x74c9f8 || (color & 0xffffff) == 0xf19150) waterMarks++;
    }

    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }

    public void onInitializeClient() { ClientTickEvents.END_CLIENT_TICK.register(this::run); }

    private void run(Minecraft mc) {
        if (!started && mc.gui.screen() instanceof TitleScreen && mc.gui.overlay() == null) {
            started = true;
            var parent = mc.gui.screen();
            var menu = (AbstractConfigScreen) new Menu().getModConfigScreenFactory().create(parent);
            mc.gui.setScreen(menu);
            var categories = menu.getCategorizedEntries();
            require(categories.size() == 2 && categories.containsKey(SpongePlanner.text("general"))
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
        tick++;
        if (tick == 30) {
            var id = mc.player.getUUID();
            server.execute(() -> {
                try {
                    var sp = server.getPlayerList().getPlayer(id);
                    var level = sp.level();
                    var o = sp.blockPosition();
                    fixture(level, o.above(18), 0);
                    fixture(level, o.above(36), 1);
                    fixture(level, o.above(54), 2);
                    fixture(level, o.above(72), 3);
                    var a = o.offset(0, -1, 3);
                    for (int x = -2; x <= 2; x++) for (int z = -1; z <= 1; z++) {
                        var floor = a.offset(x, 0, z);
                        level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                        level.setBlockAndUpdate(floor.above(), Blocks.WATER.defaultBlockState());
                    }
                    sp.getInventory().setItem(0, new ItemStack(Items.SPONGE, 1));
                    sp.getInventory().setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, new ItemStack(Items.WATER_BUCKET));
                    sp.inventoryMenu.broadcastChanges();
                    focus = a;
                } catch (Throwable t) { error = t; }
            });
        }
        if (focus == null) { require(tick < 180, "world setup did not finish"); return; }
        Vec3 aim = Vec3.atCenterOf(focus).add(0, .5, 0).subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-aim.x, aim.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(aim.y, Math.hypot(aim.x, aim.z))));
        var result = SpongePlanner.current();
        if (hidden == 0 && result != null && !result.absorbed().isEmpty() && marks > 0 && waterMarks > 0) {
            hidden = tick;
            require(observedAlpha == 65 * 255 / 100, "renderer ignored opacity from Cloth");
            net.minecraft.client.Screenshot.grab(mc, false);
            System.out.printf("SPONGE RENDER PASS: %d water cells, %d placement and %d water draws%n", result.absorbed().size(), marks, waterMarks);
            var id = mc.player.getUUID();
            server.execute(() -> {
                try {
                    var p = server.getPlayerList().getPlayer(id);
                    require(p.level().getFluidState(focus.above()).is(FluidTags.WATER), "preview changed real pool");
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
                p.getInventory().setItem(0, ItemStack.EMPTY);
                p.inventoryMenu.broadcastChanges();
            });
        }
        if (handPhase == 1 && mc.player.getMainHandItem().isEmpty() && result != null && !result.absorbed().isEmpty()) {
            require(mc.player.getOffhandItem().is(Items.SPONGE), "offhand setup changed");
            handPhase = 2;
            var id = mc.player.getUUID();
            server.execute(() -> {
                var p = server.getPlayerList().getPlayer(id);
                p.getInventory().setItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND, ItemStack.EMPTY);
                p.inventoryMenu.broadcastChanges();
            });
        }
        if (handPhase == 2 && mc.player.getOffhandItem().isEmpty() && result == null) {
            handPhase = 3;
            System.out.println("SPONGE HANDS PASS: main hand wins with both tools, offhand alone works, putting it away clears the preview");
            System.out.println("SPONGE PROBE PASS: vanilla cell parity, Cloth menu, real preview, unchanged pool and empty-hand cleanup");
            mc.stop();
        }
        require(tick < 350, "no visible preview, markers=" + marks + "/" + waterMarks + ", hit=" + mc.hitResult + ", plan=" + result);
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
