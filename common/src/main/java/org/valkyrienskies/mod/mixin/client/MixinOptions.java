package org.valkyrienskies.mod.mixin.client;

import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.render.batched.DistantShips;

@Mixin(Options.class)
public abstract class MixinOptions {
    @Inject(method = "setServerRenderDistance", at = @At("TAIL"))
    private void vs$onServerRenderDistanceChanged(final int serverRenderDistance, final CallbackInfo ci) {
        DistantShips.markViewDistanceDirty();
    }
}
