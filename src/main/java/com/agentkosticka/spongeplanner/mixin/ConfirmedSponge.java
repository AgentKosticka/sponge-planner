package com.agentkosticka.spongeplanner.mixin;

import com.agentkosticka.spongeplanner.SpongePlanner;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only an actual server update confirms a displacement-only (dry) sponge. */
@Mixin(ClientPacketListener.class)
abstract class ConfirmedSponge {
    @Inject(method="handleBlockUpdate",at=@At("RETURN"))
    private void spongePlanner$single(ClientboundBlockUpdatePacket packet,CallbackInfo ci){
        SpongePlanner.serverConfirmedBlock(packet.getPos(),packet.getBlockState());
    }
    @Inject(method="handleChunkBlocksUpdate",at=@At("RETURN"))
    private void spongePlanner$section(ClientboundSectionBlocksUpdatePacket packet,CallbackInfo ci){
        packet.runUpdates(SpongePlanner::serverConfirmedBlock);
    }
}
