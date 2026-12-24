package org.valkyrienskies.mod.mixin.mod_compat.create.entity;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.gantry.GantryContraptionEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(value = GantryContraptionEntity.class, remap = false)
public abstract class MixinGantryContraptionEntity {
    @Shadow
    Direction movementAxis;

    @ModifyExpressionValue(
        method = "checkPinionShaft",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction$Axis;choose(DDD)D", remap = true),
        require = 0
    )
    private double vs$localShaftCoord(final double coord) {
        return coord - vs$axisOrigin((GantryContraptionEntity) (Object) this);
    }

    @ModifyExpressionValue(
        method = "sendPacket",
        at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/gantry/"
            + "GantryContraptionEntity;getAxisCoord()D")
    )
    private double vs$sendOffset(final double coord) {
        return coord - vs$axisOrigin((GantryContraptionEntity) (Object) this);
    }

    @ModifyExpressionValue(
        method = "handlePacket",
        at = @At(value = "FIELD", target = "Lcom/simibubi/create/content/contraptions/gantry/"
            + "GantryContraptionUpdatePacket;coord:D"),
        require = 0
    )
    private static double vs$receiveOffset(final double coord, @Local final GantryContraptionEntity gantry) {
        final int origin = vs$axisOrigin(gantry);
        return Math.abs(coord) < Math.abs(coord - origin) ? origin + coord : coord;
    }

    @Unique
    private static int vs$axisOrigin(final GantryContraptionEntity gantry) {
        if (gantry.getContraption() == null) return 0;
        final BlockPos anchor = gantry.getContraption().anchor;
        if (!VSGameUtilsKt.isBlockInShipyard(gantry.level(), anchor)) return 0;
        final Direction.Axis axis = ((MixinGantryContraptionEntity) (Object) gantry).movementAxis.getAxis();
        return axis.isHorizontal() ? axis.choose(anchor.getX(), anchor.getY(), anchor.getZ()) : 0;
    }
}
