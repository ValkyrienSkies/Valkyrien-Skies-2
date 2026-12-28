package org.valkyrienskies.mod.mixin.feature.sound.client;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.MinecartSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.audio.VelocityTickableSoundInstance;

@Mixin(MinecartSoundInstance.class)
public abstract class MixinMinecartSoundInstance extends AbstractTickableSoundInstance {
    @Shadow @Final private AbstractMinecart minecart;

    protected MixinMinecartSoundInstance(final SoundEvent sound, final SoundSource source, final RandomSource random) {
        super(sound, source, random);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void vs$initializePosition(final CallbackInfo ci) {
        vs$copyPosition();
        ((VelocityTickableSoundInstance) this).updateVelocity();
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void vs$updatePosition(final CallbackInfo ci) {
        vs$copyPosition();
    }

    @Unique
    private void vs$copyPosition() {
        x = minecart.getX();
        y = minecart.getY();
        z = minecart.getZ();
    }
}
