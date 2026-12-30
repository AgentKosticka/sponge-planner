package com.agentkosticka.spongeplanner.probe;

import com.agentkosticka.spongeplanner.GameProbe;
import com.agentkosticka.spongeplanner.CapGameProbe;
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
    @Inject(method="fill(IIIII)V",at=@At("HEAD"))
    private void tracer(int x,int y,int right,int bottom,int color,CallbackInfo info){
        if(color==0xa0142028 && x==-1 && y==-6)com.agentkosticka.spongeplanner.DividerGameProbe.spinning=true;
        if((color&0xffffff)==0xffdf36 && x==7 && y==0 && bottom==1 && right>9)
            com.agentkosticka.spongeplanner.DividerGameProbe.traced=true;
    }

    @Inject(method="text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",at=@At("HEAD"))
    private void routeCount(Font font,FormattedCharSequence words,int x,int y,int color,boolean shadow,CallbackInfo info) {
        if(!Boolean.getBoolean("sponge.routeProbe")&&!Boolean.getBoolean("sponge.areaProbe")&&!Boolean.getBoolean("sponge.drainageProbe")&&!Boolean.getBoolean("sponge.capProbe")) return;
        var text=new StringBuilder(); words.accept((i,style,cp)->{text.appendCodePoint(cp);return true;});
        String s=text.toString(); rejectNavigation(s);
        if(Boolean.getBoolean("sponge.capProbe")&&s.startsWith("Water left:")&&s.contains("+ blocks")) {
            var gui=(GuiGraphicsExtractor)(Object)this;
            if(x<0||x+font.width(words)>gui.guiWidth()||y<0||y+font.lineHeight>gui.guiHeight())throw new AssertionError("clipped water limit: "+s);
            CapGameProbe.limitLabel=s;
        }
        if(!s.startsWith("Sponges needed:") && !s.startsWith("Sponges planned:")) return;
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
        rejectNavigation(text);
        if(text.endsWith(" to survey")) {
            GameProbe.areaHintVisible=true;
            var gui=(GuiGraphicsExtractor)(Object)this;
            if(x-font.width(label)/2<0 || x+(font.width(label)+1)/2>gui.guiWidth() || y<0 || y+font.lineHeight>gui.guiHeight())
                throw new AssertionError("clipped long-range survey hint");
        }
        if (!text.equals("Better placement found") && !text.contains(" drained · refill edges: ")) return;
        var gui = (GuiGraphicsExtractor)(Object)this;
        if (x - font.width(label) / 2 < 0 || x + (font.width(label) + 1) / 2 > gui.guiWidth()
                || y < 0 || y + font.lineHeight > gui.guiHeight()) throw new AssertionError("clipped preview label: " + text);
        if (text.equals("Better placement found")) GameProbe.aimHint = text;
        else GameProbe.countsVisible = true;
    }
    private static void rejectNavigation(String text) {
        if(text.equals("Refill likely")||text.startsWith("Aim ")||text.startsWith("Move closer to yellow")||text.startsWith("Placement lined up")
                ||text.startsWith("Turn around toward yellow")||text.startsWith("Partial view"))
            throw new AssertionError("Obsolete directional HUD label: "+text);
    }
}
