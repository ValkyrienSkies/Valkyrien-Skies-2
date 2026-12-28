package org.valkyrienskies.mod.mixin.mod_compat.create.entity;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.contraptions.gantry.GantryContraptionEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.mixinducks.mod_compat.create.MixinGantryContraptionEntityDuck;

@Mixin(value = GantryContraptionEntity.class, remap = false)
public abstract class MixinGantryContraptionEntity implements MixinGantryContraptionEntityDuck {
    @Shadow
    Direction movementAxis;

    @ModifyExpressionValue(
        method = "checkPinionShaft",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction$Axis;choose(DDD)D", remap = true),
        require = 0
    )
    private double vs$localShaftCoord(final double coord) {
        return coord - vs$axisOrigin();
    }

    @ModifyExpressionValue(
        method = "sendPacket",
        at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/gantry/"
            + "GantryContraptionEntity;getAxisCoord()D")
    )
    private double vs$sendOffset(final double coord) {
        return coord - vs$axisOrigin();
    }

    @Override
    public int vs$axisOrigin() {
        final GantryContraptionEntity gantry = (GantryContraptionEntity) (Object) this;
        if (gantry.getContraption() == null) return 0;
        final BlockPos anchor = gantry.getContraption().anchor;
        if (!VSGameUtilsKt.isBlockInShipyard(gantry.level(), anchor)) return 0;
        final Direction.Axis axis = movementAxis.getAxis();
        return axis.isHorizontal() ? axis.choose(anchor.getX(), anchor.getY(), anchor.getZ()) : 0;
    }
}
