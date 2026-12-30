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
        assertEquals(71,s.opacity);assertFalse(s.showRoute);assertEquals(.6,s.hudX);
        s.save(f);
        assertFalse(Files.readString(f).contains("areaRadius"));
    }
    @Test void oldLimitIsIgnored() throws Exception {
        var f=temp.resolve("old.json");
        Files.writeString(f,"{\"maxWaterBlocks\":64}");
        PreviewSettings.load(f).save(f);
        assertFalse(Files.readString(f).contains("maxWaterBlocks"));
    }

    @Test void waterClickSettingsRoundTripIndependently() throws Exception {
        var path=temp.resolve("pace.json");
        var settings=PreviewSettings.load(path);
        assertTrue(settings.assumeSourceRenewal);
        assertTrue(settings.midairClick && settings.midairPlanning);
        settings.midairClick=false;
        settings.save(path);
        var saved=PreviewSettings.load(path);
        assertTrue(saved.assumeSourceRenewal);
        assertTrue(saved.midairPlanning);
        assertFalse(saved.midairClick);
    }
}
