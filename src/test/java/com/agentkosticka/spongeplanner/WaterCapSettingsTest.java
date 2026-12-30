package com.agentkosticka.spongeplanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
final class WaterCapSettingsTest {
    @TempDir Path temp;
    @Test void oldRadiusConfigMigratesWithoutLosingUserPreferences() throws Exception {
        var f=temp.resolve("old.json");
        Files.writeString(f,"{\"areaRadius\": 4, \"opacity\": 71, \"showRoute\": false, \"hudX\": 0.6}");
        var s=PreviewSettings.load(f);
        assertEquals(WaterSurvey.DEFAULT_MAX_WATER,s.maxWaterBlocks);
        assertEquals(71,s.opacity);assertFalse(s.showRoute);assertEquals(.6,s.hudX);
        s.maxWaterBlocks=4096;s.save(f);
        assertFalse(Files.readString(f).contains("areaRadius"));
        assertEquals(4096,PreviewSettings.load(f).maxWaterBlocks);
    }
    @Test void malformedNumericLimitsAreClampedToTheSupportedBudget() throws Exception {
        var f=temp.resolve("limits.json");
        Files.writeString(f,"{\"maxWaterBlocks\":-1}");
        assertEquals(WaterSurvey.MIN_MAX_WATER, PreviewSettings.load(f).maxWaterBlocks);
        Files.writeString(f,"{\"maxWaterBlocks\":999999}");
        assertEquals(WaterSurvey.MAX_MAX_WATER, PreviewSettings.load(f).maxWaterBlocks);
    }

    @Test void waterClickSettingsRoundTripIndependently() throws Exception {
        var path=temp.resolve("pace.json");
        var settings=PreviewSettings.load(path);
        assertTrue(settings.assumeSourceRenewal);
        assertTrue(settings.midairClick && settings.midairPlanning);
        settings.midairClick=false;settings.maxWaterBlocks=2048;
        settings.save(path);
        var saved=PreviewSettings.load(path);
        assertTrue(saved.assumeSourceRenewal);
        assertTrue(saved.midairPlanning);
        assertFalse(saved.midairClick);
        assertEquals(2048,saved.maxWaterBlocks);
    }
}
