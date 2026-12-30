package com.agentkosticka.spongeplanner;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/** No settings are changed until Done; Escape returns to Cloth without saving. */
final class HudEditScreen extends Screen {
    private final Screen parent;
    private HudPosition position;
    private boolean moving;
    private double grabX,grabY;
    private static List<HudPanel.Row> previewRows() { return List.of(
            new HudPanel.Row(SpongePlanner.text("area.header",165),0x7ad8d2),
            new HudPanel.Row(SpongePlanner.text("area.sponges_needed",3),0xe9ece3),
            new HudPanel.Row(SpongePlanner.text("area.sources_flows",128,37),0xe9ece3),
            new HudPanel.Row(SpongePlanner.text("area.move").copy().append(" · ").append(SpongePlanner.text("area.count",57)),0xffda63),
            new HudPanel.Row(SpongePlanner.text("area.clear",SpongePlanner.areaKey.getTranslatedKeyMessage()),0xb9cfc5)); }

    HudEditScreen(Screen parent) {
        super(SpongePlanner.text("hud.reposition"));
        this.parent=parent; position=SpongePlanner.SETTINGS.hudPosition();
    }
    @Override protected void init() {
        moving=false;
        int buttonW=Math.min(100,Math.max(1,(width-16)/2)),y=Math.max(0,height-27);
        addRenderableWidget(Button.builder(Component.translatable("controls.reset"),b->position=HudPosition.DEFAULT)
                .bounds(width/2-buttonW-3,y,buttonW,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"),b->{
            SpongePlanner.SETTINGS.setHudPosition(position);
            SpongePlanner.SETTINGS.save(SpongePlanner.FILE);
            onClose();
        }).bounds(width/2+3,y,buttonW,20).build());
    }
    HudPanel.Layout previewLayout() { return HudPanel.layout(font,width,height,previewRows(),position); }
    @Override public void extractRenderState(GuiGraphicsExtractor gui) {
        gui.centeredText(font,title,width/2,Math.max(6,height-49),0xffffffff);
        gui.centeredText(font,SpongePlanner.text("hud.drag"),width/2,Math.max(6,height-38),0xffb9cfc5);
        HudPanel.paint(gui,font,previewLayout());
        super.extractRenderState(gui);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick) {
        if(super.mouseClicked(event,doubleClick)) return true;
        var b=previewLayout().bounds();
        if(!event.isLeftMouse() || !b.contains(event.x(),event.y())) return false;
        moving=true; grabX=event.x()-b.x(); grabY=event.y()-b.y();
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        if(!moving || !event.isLeftMouse()) return super.mouseDragged(event,dx,dy);
        var b=previewLayout().bounds();
        position=position.movedTo(event.x()-grabX,event.y()-grabY,width,height,b.width(),b.height());
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if(moving && event.isLeftMouse()) { moving=false; return true; }
        return super.mouseReleased(event);
    }
    @Override public void onClose() { moving=false; minecraft.gui.setScreen(parent); }
}
