package org.valkyrienskies.mod.mixin.mod_compat.leawind;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "com.github.leawind.thirdperson.util.math.Zone", remap = false)
public abstract class MixinZone {
    @Shadow @Final public double min;
    @Shadow @Final public double max;

    @ModifyVariable(method = "withMin", at = @At("HEAD"), argsOnly = true, require = 0)
    private double vs$minimum(final double value) {
        return value > max && value - max < 1.0e-7 ? max : value;
    }

    @ModifyVariable(method = "withMax", at = @At("HEAD"), argsOnly = true, require = 0)
    private double vs$maximum(final double value) {
        return value < min && min - value < 1.0e-7 ? min : value;
    }
}
