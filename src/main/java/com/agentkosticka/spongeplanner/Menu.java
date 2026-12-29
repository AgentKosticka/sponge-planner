package com.agentkosticka.spongeplanner;

import com.mojang.blaze3d.platform.InputConstants;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class Menu implements ModMenuApi {
    @Override public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return FabricLoader.getInstance().isModLoaded("cloth-config") ? Cloth.factory() : ModMenuApi.super.getModConfigScreenFactory();
    }

    private static final class Cloth {
        static ConfigScreenFactory<?> factory() {
            return parent -> {
                var s = SpongePlanner.SETTINGS;
                var builder = me.shedaniel.clothconfig2.api.ConfigBuilder.create()
                        .setParentScreen(parent).setTitle(SpongePlanner.text("title"));
                var entries = builder.entryBuilder();
                var general = builder.getOrCreateCategory(SpongePlanner.text("general"));
                general.addEntry(entries.startBooleanToggle(SpongePlanner.text("enabled"), s.enabled)
                        .setDefaultValue(true).setSaveConsumer(v -> s.enabled = v).build());
                general.addEntry(entries.startBooleanToggle(SpongePlanner.text("compare"), s.compare)
                        .setTooltip(SpongePlanner.text("compare.tip")).setDefaultValue(true).setSaveConsumer(v -> s.compare = v).build());
                var key = SpongePlanner.toggle;
                general.addEntry(entries.startKeyCodeField(Component.translatable(key.getName()), InputConstants.getKey(key.saveString()))
                        .setDefaultValue(key.getDefaultKey()).setAllowModifiers(false).setKeySaveConsumer(key::setKey).build());
                var overlay = builder.getOrCreateCategory(SpongePlanner.text("overlay"));
                overlay.addEntry(entries.startBooleanToggle(SpongePlanner.text("water"), s.showWater)
                        .setDefaultValue(true).setSaveConsumer(v -> s.showWater = v).build());
                overlay.addEntry(entries.startBooleanToggle(SpongePlanner.text("edges"), s.showEdges)
                        .setTooltip(SpongePlanner.text("edges.tip")).setDefaultValue(true).setSaveConsumer(v -> s.showEdges = v).build());
                overlay.addEntry(entries.startBooleanToggle(SpongePlanner.text("label"), s.showLabel)
                        .setDefaultValue(true).setSaveConsumer(v -> s.showLabel = v).build());
                overlay.addEntry(entries.startIntSlider(SpongePlanner.text("opacity"), s.opacity, 0, 100)
                        .setDefaultValue(50).setTextGetter(v -> Component.literal(v + "%")).setSaveConsumer(v -> s.opacity = v).build());
                return builder.setSavingRunnable(() -> {
                    KeyMapping.resetMapping();
                    Minecraft.getInstance().options.save();
                    s.save(SpongePlanner.FILE);
                    SpongePlanner.invalidate();
                }).build();
            };
        }
    }
}
