package org.valkyrienskies.mod.mixin.mod_compat.create.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.gantry.GantryContraptionEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.mixinducks.mod_compat.create.MixinGantryContraptionEntityDuck;

@Mixin(value = GantryContraptionEntity.class, remap = false)
public abstract class MixinGantryContraptionEntityClient {
    @ModifyExpressionValue(
        method = "handlePacket",
        at = @At(value = "FIELD", target = "Lcom/simibubi/create/content/contraptions/gantry/"
            + "GantryContraptionUpdatePacket;coord:D"),
        require = 0
    )
    private static double vs$receiveOffset(final double coord, @Local final GantryContraptionEntity gantry) {
        final int origin = ((MixinGantryContraptionEntityDuck) gantry).vs$axisOrigin();
        return Math.abs(coord) < Math.abs(coord - origin) ? origin + coord : coord;
    }
}
