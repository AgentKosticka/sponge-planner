package com.agentkosticka.spongeplanner.probe;

import com.agentkosticka.spongeplanner.GameProbe;
import com.agentkosticka.spongeplanner.RouteGameProbe;
import com.agentkosticka.spongeplanner.DrainageGameProbe;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
abstract class HudProbe {
    @Inject(method="text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",at=@At("HEAD"))
    private void routeCount(Font font,FormattedCharSequence words,int x,int y,int color,boolean shadow,CallbackInfo info) {
        if(!Boolean.getBoolean("sponge.routeProbe")&&!Boolean.getBoolean("sponge.areaProbe")&&!Boolean.getBoolean("sponge.drainageProbe")) return;
        var text=new StringBuilder(); words.accept((i,style,cp)->{text.appendCodePoint(cp);return true;});
        String s=text.toString(); if(!s.startsWith("Sponges needed:") && !s.startsWith("Sponges planned:")) return;
        var gui=(GuiGraphicsExtractor)(Object)this;
        if(x<0 || x+font.width(words)>gui.guiWidth() || y<0 || y+font.lineHeight>gui.guiHeight()) throw new AssertionError("clipped sponge count: "+s);
        GameProbe.areaSpongeLabel=s; RouteGameProbe.countLabel(s);
    }
    @Inject(method="text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V",at=@At("HEAD"))
    private void fractionalBadge(Font font,String text,int x,int y,int color,boolean shadow,CallbackInfo info) {
        if(Boolean.getBoolean("sponge.drainageProbe")&&"1".equals(text)&&x==2&&y==2) {
            var pose=((GuiGraphicsExtractor)(Object)this).pose();DrainageGameProbe.badge(pose.m20(),pose.m21());
        }
    }
    @Inject(method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V", at = @At("HEAD"))
    private void label(Font font, Component label, int x, int y, int color, CallbackInfo info) {
        String text = label.getString();
        if(text.endsWith(": survey this water")) {
            GameProbe.areaHintVisible=true;
            var gui=(GuiGraphicsExtractor)(Object)this;
            if(x-font.width(label)/2<0 || x+(font.width(label)+1)/2>gui.guiWidth() || y<0 || y+font.lineHeight>gui.guiHeight())
                throw new AssertionError("clipped long-range survey hint");
        }
        if (!text.startsWith("Aim ") && !text.contains(" drained · refill edges: ")) return;
        var gui = (GuiGraphicsExtractor)(Object)this;
        if (x - font.width(label) / 2 < 0 || x + (font.width(label) + 1) / 2 > gui.guiWidth()
                || y < 0 || y + font.lineHeight > gui.guiHeight()) throw new AssertionError("clipped preview label: " + text);
        if (text.startsWith("Aim ")) GameProbe.aimHint = text;
        else GameProbe.countsVisible = true;
    }
}
