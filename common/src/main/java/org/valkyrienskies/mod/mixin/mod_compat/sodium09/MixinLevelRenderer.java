package org.valkyrienskies.mod.mixin.mod_compat.sodium09;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.render.light.ShipLightUpdates;

/** Rebuilds the ship light once a frame, before its first layer. */
@Mixin(LevelRenderer.class)
public class MixinLevelRenderer {
    @Shadow
    private @Nullable ClientLevel level;

    @Unique
    private final ShipLightUpdates vs$shipLightUpdates = new ShipLightUpdates();

    @Inject(method = "tick", at = @At("HEAD"))
    private void updateDynamicLight(final CallbackInfo ci) {
        vs$shipLightUpdates.tick(level);
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void vs$updateShipLightBeforeRender(final CallbackInfo ci) {
        vs$shipLightUpdates.beforeRender(level);
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void vs$clearPendingShipLight(final CallbackInfo ci) {
        vs$shipLightUpdates.clear();
    }
}
