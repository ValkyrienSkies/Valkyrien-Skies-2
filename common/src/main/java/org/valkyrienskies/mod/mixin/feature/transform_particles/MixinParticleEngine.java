package org.valkyrienskies.mod.mixin.feature.transform_particles;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.ShipParticleCarry;
import org.valkyrienskies.mod.client.ShipParticlePlacement;
import org.valkyrienskies.mod.mixinducks.client.ParticleDuck;

@Mixin(ParticleEngine.class)
public class MixinParticleEngine {

    @Unique
    private static final String PARTICLE_RENDER =
        "Lnet/minecraft/client/particle/Particle;render(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V";

    @Inject(method = "tick", at = @At("HEAD"))
    private void forgetShipTicks(final CallbackInfo ci) {
        ShipParticlePlacement.forgetTicks();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void endCarriedTicks(final CallbackInfo ci) {
        ShipParticleCarry.level = null;
    }

    // Subclass constructors run after Particle's, so the carry starts here
    @Inject(method = "add", at = @At("HEAD"))
    private void carryShipParticle(final Particle particle, final CallbackInfo ci) {
        ((ParticleDuck) particle).vs$carry();
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void forgetDrawnPieces(final CallbackInfo ci) {
        ShipParticlePlacement.forgetDrawn();
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = PARTICLE_RENDER))
    private void drawCarried(final CallbackInfo ci, @Local final Particle particle, @Local(argsOnly = true) final float partialTick) {
        if (((ParticleDuck) particle).vs$carried()) {
            ((ParticleDuck) particle).vs$drawStart(partialTick);
        }
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = PARTICLE_RENDER, shift = At.Shift.AFTER))
    private void drawnCarried(final CallbackInfo ci, @Local final Particle particle) {
        if (((ParticleDuck) particle).vs$carried()) {
            ((ParticleDuck) particle).vs$drawEnd();
        }
    }

    @Inject(method = "tickParticle", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/Particle;tick()V"))
    private void tickCarried(final Particle particle, final CallbackInfo ci) {
        if (((ParticleDuck) particle).vs$carried()) {
            ((ParticleDuck) particle).vs$tickStart();
        }
    }

    @Inject(method = "tickParticle", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/Particle;tick()V",
        shift = At.Shift.AFTER))
    private void tickedCarried(final Particle particle, final CallbackInfo ci) {
        if (((ParticleDuck) particle).vs$carried()) {
            ((ParticleDuck) particle).vs$tickEnd();
        }
    }
}
