package com.agentkosticka.spongeplanner;

import me.shedaniel.clothconfig2.gui.AbstractConfigScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/** Exercises the actual Cloth button, editor input, and JSON persistence on a native client. */
final class HudEditorGameProbe {
    private int phase,ticks,wait;
    private AbstractConfigScreen cloth;
    private Button entry;
    private int realWidth,realHeight;
    private static void require(boolean value,String detail) { if(!value) throw new AssertionError(detail); }
    private static MouseButtonEvent mouse(double x,double y) { return new MouseButtonEvent(x,y,new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,0)); }
    private static void click(net.minecraft.client.gui.screens.Screen screen,Button button) {
        var m=mouse(button.getX()+button.getWidth()/2.0,button.getY()+button.getHeight()/2.0);
        require(screen.mouseClicked(m,false),"button did not consume real mouse input: "+button.getMessage());
        screen.mouseReleased(m);
    }
    private static Button button(HudEditScreen editor,String key) {
        return editor.children().stream().filter(c->c instanceof Button b && b.getMessage().equals(Component.translatable(key)))
                .map(c->(Button)c).findFirst().orElseThrow();
    }
    private static void drag(HudEditScreen editor,double x,double y) {
        var b=editor.previewLayout().bounds(); var start=mouse(b.x()+2,b.y()+2); var end=mouse(x,y);
        require(editor.mouseClicked(start,false),"preview drag did not start");
        require(editor.mouseDragged(end,x-start.x(),y-start.y()),"preview drag did not continue");
        require(editor.mouseReleased(end),"preview drag did not end");
    }
    void update(Minecraft mc) {
        if(++ticks>400) throw new AssertionError("HUD editor native probe timed out phase "+phase);
        if(wait>0) { wait--; return; }
        if(phase==0 && mc.gui.screen() instanceof TitleScreen && mc.gui.overlay()==null) {
            SpongePlanner.SETTINGS.setHudPosition(HudPosition.DEFAULT); SpongePlanner.SETTINGS.save(SpongePlanner.FILE);
            cloth=(AbstractConfigScreen)new Menu().getModConfigScreenFactory().create(mc.gui.screen());
            cloth.selectedCategoryIndex=new java.util.ArrayList<>(cloth.getCategorizedEntries().keySet()).indexOf(SpongePlanner.text("overlay"));
            require(cloth.selectedCategoryIndex>=0,"overlay category missing");
            var row=cloth.getCategorizedEntries().get(SpongePlanner.text("overlay")).stream().filter(e->e instanceof Menu.HudEditorEntry).findFirst().orElseThrow();
            entry=(Button)((Menu.HudEditorEntry)row).children().getFirst();
            mc.gui.setScreen(cloth); phase=1; wait=8;
        } else if(phase==1 && mc.gui.screen()==cloth) {
            click(cloth,entry); phase=2; wait=6;
        } else if(phase==2 && mc.gui.screen() instanceof HudEditScreen editor) {
            drag(editor,editor.width+50,editor.height+50);
            var b=editor.previewLayout().bounds(); require(b.x()+b.width()<=editor.width && b.y()+b.height()<=editor.height,"drag exceeded screen");
            require(b.x()>HudPosition.MARGIN_X && b.y()>HudPosition.MARGIN_Y,"drag did not reposition");
            require(PreviewSettings.load(SpongePlanner.FILE).hudPosition().equals(HudPosition.DEFAULT),"drag persisted before Done");
            require(editor.keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE,0,0,false)),"Escape not handled");
            require(mc.gui.screen()==cloth,"Escape did not return to same Cloth screen");
            require(PreviewSettings.load(SpongePlanner.FILE).hudPosition().equals(HudPosition.DEFAULT),"Escape saved drag");
            phase=3; wait=8;
        } else if(phase==3 && mc.gui.screen()==cloth) {
            click(cloth,entry); phase=4; wait=6;
        } else if(phase==4 && mc.gui.screen() instanceof HudEditScreen editor) {
            drag(editor,editor.width+50,editor.height+50);
            realWidth=editor.width; realHeight=editor.height;
            editor.resize(Math.max(100,realWidth/2),Math.max(100,realHeight/2));
            var small=editor.previewLayout().bounds(); require(small.x()>=0 && small.y()>=0 && small.x()+small.width()<=editor.width && small.y()+small.height()<=editor.height,"resize overflowed");
            editor.resize(realWidth,realHeight);
            click(editor,button(editor,"gui.done"));
            require(mc.gui.screen()==cloth,"Done did not return to same Cloth screen");
            var stored=PreviewSettings.load(SpongePlanner.FILE).hudPosition(); require(stored.equals(new HudPosition(1,1)),"Done persisted wrong normalized anchor: "+stored);
            phase=5; wait=8;
        } else if(phase==5 && mc.gui.screen()==cloth) {
            click(cloth,entry); phase=6; wait=6;
        } else if(phase==6 && mc.gui.screen() instanceof HudEditScreen editor) {
            var b=editor.previewLayout().bounds(); require(b.x()>HudPosition.MARGIN_X && b.y()>HudPosition.MARGIN_Y,"reopened editor forgot prior anchor");
            click(editor,button(editor,"controls.reset")); b=editor.previewLayout().bounds(); require(b.x()==HudPosition.MARGIN_X && b.y()==HudPosition.MARGIN_Y,"Reset did not restore default");
            click(editor,button(editor,"gui.done"));
            require(PreviewSettings.load(SpongePlanner.FILE).hudPosition().equals(HudPosition.DEFAULT),"Reset+Done not saved");
            System.out.println("SPONGE PROBE PASS: native Cloth button, drag, Escape, resize, Done persistence, reopen and reset"); mc.stop(); phase=7;
        }
    }
}
