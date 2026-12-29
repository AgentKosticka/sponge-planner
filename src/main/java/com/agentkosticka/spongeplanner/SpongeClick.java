package com.agentkosticka.spongeplanner;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Arrays;

/** Identify blocks that may consume a click without ever calling their interaction handler. */
final class SpongeClick {
    private static final Class<?>[] EMPTY={BlockState.class,Level.class,BlockPos.class,Player.class,BlockHitResult.class};
    private static final Class<?>[] ITEM={ItemStack.class,BlockState.class,Level.class,BlockPos.class,Player.class,InteractionHand.class,BlockHitResult.class};
    private static final ClassValue<Boolean> INTERACTIVE=new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> cls) {
            try {
                for(var t=cls;t!=null && t!=Block.class;t=t.getSuperclass()) for(var m:t.getDeclaredMethods()) {
                    if(m.getReturnType()==InteractionResult.class && (Arrays.equals(m.getParameterTypes(),EMPTY)
                            || Arrays.equals(m.getParameterTypes(),ITEM))) return true;
                }
                return false;
            } catch (LinkageError | SecurityException ignored) {
                // Optional mod classes can be absent on a client. Don't promise a clear click.
                return true;
            }
        }
    };
    static boolean mightUse(Class<? extends Block> type) { return INTERACTIVE.get(type); }
    static boolean shouldSneak(Minecraft mc,BlockPos support) {
        return !mc.player.isSecondaryUseActive() && mightUse(mc.level.getBlockState(support).getBlock().getClass());
    }
}
