package org.valkyrienskies.mod.forge.mixin.compat.legendarysurvivaloverhaul;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "sfiomn.legendarysurvivaloverhaul.common.temperature.BlockModifier", remap = false)
public interface BlockModifierAccessor {
    @Invoker("tempInfluenceMaximumDist")
    int vs$tempInfluenceMaximumDist();
}
