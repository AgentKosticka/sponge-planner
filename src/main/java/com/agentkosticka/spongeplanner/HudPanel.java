package com.agentkosticka.spongeplanner;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Shared panel measurement and painting for gameplay and the HUD editor. */
final class HudPanel {
    record Row(Component text,int color) {}
    private record Line(FormattedCharSequence text,int color) {}
    record Layout(HudPosition.Bounds bounds,List<Line> lines,int accent,int lineHeight) {}
    private static int color(int rgb,int a) { return a<<24|rgb; }

    static Layout layout(Font font,int screenW,int screenH,List<Row> rows,HudPosition position) {
        int limit=Math.max(1,screenW-2*HudPosition.MARGIN_X-12);
        var lines=new ArrayList<Line>(); int textWidth=0;
        for(var row:rows) for(var piece:font.split(row.text(),limit)) {
            textWidth=Math.max(textWidth,Math.min(limit,font.width(piece)));
            lines.add(new Line(piece,row.color()));
        }
        int lineHeight=font.lineHeight+2;
        int panelW=Math.min(Math.max(0,screenW-2*HudPosition.MARGIN_X),textWidth+11);
        int panelH=Math.min(Math.max(0,screenH-2*HudPosition.MARGIN_Y),lines.size()*lineHeight+6);
        return new Layout(position.bounds(screenW,screenH,panelW,panelH),List.copyOf(lines),rows.isEmpty()?0x7ad8d2:rows.getFirst().color(),lineHeight);
    }

    static void paint(GuiGraphicsExtractor gui,Font font,List<Row> rows,HudPosition position) {
        paint(gui,font,layout(font,gui.guiWidth(),gui.guiHeight(),rows,position));
    }

    static void paint(GuiGraphicsExtractor gui,Font font,Layout layout) {
        var b=layout.bounds(); int x=b.x(),y=b.y(),right=x+b.width(),bottom=y+b.height();
        if(b.width()<=0 || b.height()<=0) return;
        gui.enableScissor(x,y,right,bottom);
        gui.fill(x,y,right,bottom,0xb51b2626);
        gui.fill(x,y,Math.min(right,x+2),bottom,color(layout.accent(),220));
        y+=4;
        for(var line:layout.lines()) {
            if(y>=bottom) break;
            gui.text(font,line.text(),x+6,y,color(line.color(),255),false); y+=layout.lineHeight();
        }
        gui.disableScissor();
    }
}
