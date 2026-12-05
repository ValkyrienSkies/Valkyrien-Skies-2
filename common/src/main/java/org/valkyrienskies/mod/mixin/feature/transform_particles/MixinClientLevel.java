package org.valkyrienskies.mod.mixin.feature.transform_particles;

import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.client.ShipParticleCarry;

@Mixin(ClientLevel.class)
public class MixinClientLevel {

    @Unique
    private static final String PLAY_LOCAL_SOUND =
        "playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V";

    @Unique
    private static final String PLAY_SEEDED_SOUND =
        "playSeededSound(Lnet/minecraft/world/entity/player/Player;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V";

    @ModifyVariable(method = {PLAY_LOCAL_SOUND, PLAY_SEEDED_SOUND}, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double carriedSoundX(final double x) {
        return ShipParticleCarry.active(this) ? x + ShipParticleCarry.offset().x() : x;
    }

    @ModifyVariable(method = {PLAY_LOCAL_SOUND, PLAY_SEEDED_SOUND}, at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private double carriedSoundY(final double y) {
        return ShipParticleCarry.active(this) ? y + ShipParticleCarry.offset().y() : y;
    }

    @ModifyVariable(method = {PLAY_LOCAL_SOUND, PLAY_SEEDED_SOUND}, at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private double carriedSoundZ(final double z) {
        return ShipParticleCarry.active(this) ? z + ShipParticleCarry.offset().z() : z;
    }
}
