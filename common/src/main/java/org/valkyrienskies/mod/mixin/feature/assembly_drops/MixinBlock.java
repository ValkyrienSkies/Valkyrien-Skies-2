package org.valkyrienskies.mod.mixin.feature.assembly_drops;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.assembly.AssemblyDropBlocker;

@Mixin(Block.class)
public abstract class MixinBlock {

    @Inject(method = "popResource(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/item/ItemStack;)V",
        at = @At("HEAD"), cancellable = true)
    private static void vs$skipAssembledBlockDrop(final Level level, final BlockPos pos, final ItemStack stack, final CallbackInfo ci) {
        if (AssemblyDropBlocker.isDropBlockedAt(level, pos)) ci.cancel();
    }

    @Inject(method = "popResourceFromFace", at = @At("HEAD"), cancellable = true)
    private static void vs$skipAssembledBlockFaceDrop(final Level level, final BlockPos pos, final Direction face, final ItemStack stack,
        final CallbackInfo ci) {
        if (AssemblyDropBlocker.isDropBlockedAt(level, pos)) ci.cancel();
    }

    @Inject(method = "popExperience", at = @At("HEAD"), cancellable = true)
    private void vs$skipAssembledBlockExperience(final ServerLevel level, final BlockPos pos, final int amount, final CallbackInfo ci) {
        if (AssemblyDropBlocker.isDropBlockedAt(level, pos)) ci.cancel();
    }
}
