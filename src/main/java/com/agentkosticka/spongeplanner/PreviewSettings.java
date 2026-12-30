package com.agentkosticka.spongeplanner;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class PreviewSettings {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    boolean enabled = true, compare = true, showWater = true, showEdges = true, showLabel = true;
    boolean showBoundary = true, showRoute = true, showDivider = true, assumeSourceRenewal = true;
    boolean midairPlanning = true, midairClick = true;
    int opacity = 50, maxWaterBlocks = WaterSurvey.DEFAULT_MAX_WATER;
    double hudX=0,hudY=0;

    HudPosition hudPosition() { return new HudPosition(hudX,hudY); }
    void setHudPosition(HudPosition position) { hudX=position.x(); hudY=position.y(); }

    static PreviewSettings load(Path path) {
        if (Files.notExists(path)) return new PreviewSettings();
        try (var reader = Files.newBufferedReader(path)) {
            var result = JSON.fromJson(reader, PreviewSettings.class);
            if (result == null) return new PreviewSettings();
            result.opacity = Math.clamp(result.opacity, 0, 100);
            result.maxWaterBlocks = Math.clamp(result.maxWaterBlocks,WaterSurvey.MIN_MAX_WATER,WaterSurvey.MAX_MAX_WATER);
            result.setHudPosition(result.hudPosition());
            return result;
        } catch (IOException | JsonParseException e) {
            LoggerFactory.getLogger("sponge-planner").warn("Couldn't read Sponge Planner settings", e);
            return new PreviewSettings();
        }
    }

    void save(Path path) {
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(tmp, JSON.toJson(this) + System.lineSeparator());
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LoggerFactory.getLogger("sponge-planner").warn("Couldn't save Sponge Planner settings", e);
        }
    }
}
