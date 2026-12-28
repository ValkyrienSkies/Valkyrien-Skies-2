package org.valkyrienskies.mod.mixin.accessors.client.resources.sounds;

import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractSoundInstance.class)
public interface AbstractSoundInstanceAccessor {
    @Accessor("volume")
    float vs$getVolume();

    @Accessor("pitch")
    float vs$getPitch();

    @Accessor("random")
    RandomSource vs$getRandom();
}
