package com.agentkosticka.spongeplanner.probe;

import com.agentkosticka.spongeplanner.GameProbe;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
abstract class HudProbe {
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
