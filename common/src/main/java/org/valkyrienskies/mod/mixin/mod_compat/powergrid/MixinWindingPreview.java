package org.valkyrienskies.mod.mixin.mod_compat.powergrid;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.compat.powergrid.PowerGridCompat;

@Pseudo
@Mixin(targets = "org.patryk3211.powergrid.kinetics.generator.winding.WindingPreview", remap = false)
public abstract class MixinWindingPreview {
    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lorg/patryk3211/powergrid/kinetics/generator/winding/"
            + "WindingItem;getPlacementDelta"),
        require = 0
    )
    private static int vs$previewLength(final BlockPos a, final BlockPos b, final Operation<Integer> original) {
        return PowerGridCompat.canConnect(Minecraft.getInstance().level, a, b) ? original.call(a, b) : 0;
    }
}
