package org.valkyrienskies.mod.mixin.mod_compat.create_big_cannons;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "rbasamoyai.createbigcannons.munitions.big_cannon.FuzedProjectileBlock", remap = false)
public abstract class MixinFuzedProjectileBlock {

    @ModifyExpressionValue(
        method = "detonateProjectileOnTheSpot",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atCenterOf("
            + "Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private Vec3 vs$detonationCenter(final Vec3 center, final Level level) {
        return VSGameUtilsKt.toWorldCoordinates(level, center);
    }

    @ModifyExpressionValue(
        method = "detonateProjectileOnTheSpot",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;step()Lorg/joml/Vector3f;", remap = true),
        require = 0
    )
    private Vector3f vs$detonationDirection(final Vector3f direction, final Level level, final BlockPos pos) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, pos);
        return ship == null ? direction : ship.getTransform().getShipToWorldRotation().transform(direction);
    }
}
