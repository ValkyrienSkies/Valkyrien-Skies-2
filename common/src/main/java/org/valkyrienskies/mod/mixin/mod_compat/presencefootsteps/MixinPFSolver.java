package org.valkyrienskies.mod.mixin.mod_compat.presencefootsteps;

import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toJOML;
import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toMinecraft;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "eu.ha3.presencefootsteps.world.PFSolver", remap = false)
public abstract class MixinPFSolver {
    @WrapOperation(method = "findAssociation*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos;containing(DDD)Lnet/minecraft/core/BlockPos;", remap = true),
        require = 0)
    private BlockPos vs$footPosition(final double x, final double y, final double z, final Operation<BlockPos> original,
        @Local(argsOnly = true) final LivingEntity entity) {
        final Ship ship = vs$footShip(entity);
        if (ship == null) return original.call(x, y, z);
        final Vector3d foot = ship.getWorldToShip().transformPosition(new Vector3d(x, y, z));
        final BlockPos surface = original.call(foot.x, foot.y, foot.z);
        final BlockPos support = entity.getOnPos();
        if (surface.getY() == support.getY() + 1 && entity.level().isEmptyBlock(surface)
            && !entity.level().isEmptyBlock(surface.below())) return surface.below();
        return surface;
    }

    @Unique
    private static Ship vs$footShip(final Entity entity) {
        final Ship support = VSGameUtilsKt.getLoadedShipManagingPos(entity.level(), entity.getOnPos());
        if (support != null || !(entity instanceof LivingEntity living)) return support;
        final BlockPos climbed = living.getLastClimbablePos().orElse(null);
        if (climbed == null) return null;
        final Ship ship = VSGameUtilsKt.getLoadedShipManagingPos(entity.level(), climbed);
        if (ship == null) return null;
        final Vector3d foot = ship.getWorldToShip().transformPosition(toJOML(entity.position()));
        return climbed.closerToCenterThan(toMinecraft(foot), 1.5) ? ship : null;
    }

    @WrapOperation(method = "findAssociation*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getX()D", remap = true), require = 0)
    private double vs$footX(final Entity entity, final Operation<Double> original) {
        final Ship ship = vs$footShip(entity);
        return ship == null ? original.call(entity) : ship.getWorldToShip().transformPosition(toJOML(entity.position())).x;
    }

    @WrapOperation(method = "findAssociation*", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getZ()D", remap = true), require = 0)
    private double vs$footZ(final Entity entity, final Operation<Double> original) {
        final Ship ship = vs$footShip(entity);
        return ship == null ? original.call(entity) : ship.getWorldToShip().transformPosition(toJOML(entity.position())).z;
    }

    @ModifyExpressionValue(method = {"getCollider", "findAssociation*"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;", remap = true),
        require = 0)
    private AABB vs$footBounds(final AABB bounds, @Local(argsOnly = true) final Entity entity) {
        final Ship ship = vs$footShip(entity);
        return ship == null ? bounds : toMinecraft(toJOML(bounds).transform(ship.getWorldToShip()));
    }
}
