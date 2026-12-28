package org.valkyrienskies.mod.forge.mixin.compat.outofsight;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(value = LevelRenderer.class, priority = 1100)
public abstract class MixinLevelRenderer {
    @Dynamic("Out of Sight")
    @Inject(method = "getDistanceSq", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void vs$renderDistance(final BlockEntity blockEntity, final double x, final double y, final double z,
        final CallbackInfoReturnable<Double> cir) {
        if (blockEntity.getLevel() instanceof ClientLevel level
            && VSGameUtilsKt.isBlockInShipyard(level, blockEntity.getBlockPos())) {
            cir.setReturnValue(VSGameUtilsKt.toWorldRenderCoordinates(level, blockEntity.getBlockPos().getCenter())
                .distanceToSqr(x, y, z));
        }
    }
}
