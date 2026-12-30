package com.agentkosticka.spongeplanner.mixin;

import com.agentkosticka.spongeplanner.SpongePlanner;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Client placement prediction and server corrections use this same chunk write. */
@Mixin(LevelChunk.class)
abstract class SurveyBlockChanges {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void spongePlanner$changed(BlockPos pos,BlockState value,int flags,CallbackInfoReturnable<BlockState> result) {
        if (result.getReturnValue()!=null && result.getReturnValue()!=value
                && ((LevelChunk)(Object)this).getLevel() instanceof ClientLevel level)
            SpongePlanner.observedBlockChanged(level,pos);
    }
}
