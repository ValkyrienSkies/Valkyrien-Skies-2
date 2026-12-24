package org.valkyrienskies.mod.forge.mixin.compat.reconnectiblechains;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.util.HangingLightHelper", remap = false)
public abstract class MixinHangingLightHelper {
    @Inject(method = "computeLightPos", at = @At("HEAD"), cancellable = true, require = 0)
    private static void vs$skipMovingLight(final Entity start, final Entity end, final float fraction, final float slack,
        final CallbackInfoReturnable<BlockPos> cir) {
        if (start != null && end != null && VSGameUtilsKt.getShipManaging(start) != VSGameUtilsKt.getShipManaging(end)) {
            cir.setReturnValue(null);
        }
    }
}
