package com.agentkosticka.spongeplanner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class HudPositionTest {
    @TempDir Path temp;
    @Test void defaultAndFarCornersUseScreenMargins() {
        assertEquals(new HudPosition.Bounds(5,6,120,54),HudPosition.DEFAULT.bounds(480,270,120,54));
        assertEquals(new HudPosition.Bounds(355,210,120,54),new HudPosition(1,1).bounds(480,270,120,54));
    }
    @Test void dragRoundTripsAndClampsAcrossSizes() {
        var p=HudPosition.DEFAULT.movedTo(180,120,500,300,120,60);
        assertEquals(180,p.bounds(500,300,120,60).x());
        assertEquals(120,p.bounds(500,300,120,60).y());
        for(int w:new int[]{50,150,300,1000}) for(int h:new int[]{40,80,200,600}) {
            var b=p.bounds(w,h,220,100);
            assertTrue(b.x()>=0 && b.y()>=0 && b.x()+b.width()<=w && b.y()+b.height()<=h);
        }
        assertEquals(new HudPosition(1,0),p.movedTo(5000,-5000,480,270,120,54));
        assertEquals(p,p.movedTo(50,60,30,30,50,50));
    }
    @Test void settingsBackwardCompatibilityAndFinitePersistence() throws Exception {
        var f=temp.resolve("sponge.json"); Files.writeString(f,"{\"opacity\":63}");
        var s=PreviewSettings.load(f); assertEquals(HudPosition.DEFAULT,s.hudPosition());
        s.setHudPosition(new HudPosition(.8,.65)); s.save(f);
        var loaded=PreviewSettings.load(f); assertEquals(new HudPosition(.8,.65),loaded.hudPosition()); assertEquals(63,loaded.opacity);
        Files.writeString(f,"{\"hudX\":\"NaN\",\"hudY\":100,\"opacity\":63}");
        assertEquals(new HudPosition(0,1),PreviewSettings.load(f).hudPosition());
        assertEquals(HudPosition.DEFAULT,new HudPosition(Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY));
    }
}
