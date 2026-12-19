package org.valkyrienskies.mod.mixin.feature.transform_particles;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.ShipParticleCarry;
import org.valkyrienskies.mod.client.ShipParticleShelter;
import org.valkyrienskies.mod.mixinducks.client.ParticleDuck;

@Mixin(ParticleEngine.class)
public class MixinParticleEngine {

    @Unique
    private static final String PARTICLE_RENDER =
        "Lnet/minecraft/client/particle/Particle;render(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V";

    @Unique
    private static final String RENDER = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;F)V";
    @Unique
    private static final String FORGE_RENDER = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;)V";

    @Shadow
    protected ClientLevel level;

    @Inject(method = "tick", at = @At("HEAD"))
    private void pruneShelter(final CallbackInfo ci) {
        ShipParticleShelter.prune(level);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void endCarriedTicks(final CallbackInfo ci) {
        ShipParticleCarry.level = null;
    }

    // Subclass constructors run after Particle's, so the carry starts here
    @Inject(method = "add", at = @At("HEAD"))
    private void carryShipParticle(final Particle particle, final CallbackInfo ci) {
        ((ParticleDuck) particle).vs$onAdded();
    }

    @Inject(method = {RENDER, FORGE_RENDER}, at = @At(value = "INVOKE", target = PARTICLE_RENDER))
    private void drawCarried(final CallbackInfo ci, @Local final Particle particle, @Local(argsOnly = true) final float partialTick) {
        if (((ParticleDuck) particle).vs$carried()) {
            ((ParticleDuck) particle).vs$drawStart(partialTick);
        }
    }

    @Inject(method = {RENDER, FORGE_RENDER}, at = @At(value = "INVOKE", target = PARTICLE_RENDER, shift = At.Shift.AFTER))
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
