package org.valkyrienskies.mod.forge.mixin.compat.titanium;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.common.world.RayQuery;

@Pseudo
@Mixin(targets = "com.hrznstudio.titanium.util.RayTraceUtils", remap = false)
public abstract class MixinRayTraceUtils {

    @Unique
    private static Matrix4dc vs$worldToBlock(final Level level, final BlockHitResult hit) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, hit.getBlockPos());
        if (ship == null) {
            return null;
        }
        return ship instanceof ClientShip client && RayQuery.frameTime() != null
            ? client.getRenderTransform().getWorldToShip() : ship.getWorldToShip();
    }

    @ModifyExpressionValue(
        method = "rayTraceVoxelShape",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private static Vec3 vs$localEye(final Vec3 eye, final BlockHitResult hit, final Level level) {
        final Matrix4dc transform = vs$worldToBlock(level, hit);
        return transform == null ? eye : VectorConversionsMCKt.transformPosition(transform, eye);
    }

    @ModifyExpressionValue(
        method = "rayTraceVoxelShape",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getViewVector(F)Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private static Vec3 vs$localDirection(final Vec3 view, final BlockHitResult hit, final Level level) {
        final Matrix4dc transform = vs$worldToBlock(level, hit);
        return transform == null ? view : VectorConversionsMCKt.toMinecraft(
            transform.transformDirection(VectorConversionsMCKt.toJOML(view)));
    }
}
