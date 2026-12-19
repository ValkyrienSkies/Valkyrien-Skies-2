package org.valkyrienskies.mod.mixin.feature.particle_collision;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.ParticleShipBoxes;

@Mixin(ParticleEngine.class)
public class MixinParticleEngine {

    @Shadow
    protected ClientLevel level;

    @Inject(method = "tick", at = @At("HEAD"))
    private void vs$startShipBoxes(final CallbackInfo ci) {
        ParticleShipBoxes.startEngineTick(level);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void vs$endShipBoxes(final CallbackInfo ci) {
        ParticleShipBoxes.endEngineTick();
    }
}
