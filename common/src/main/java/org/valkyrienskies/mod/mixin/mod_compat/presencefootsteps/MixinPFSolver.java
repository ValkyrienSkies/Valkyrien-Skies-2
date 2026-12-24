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
        final Ship ship = VSGameUtilsKt.getLoadedShipManagingPos(entity.level(), entity.getOnPos());
        if (ship == null) return original.call(x, y, z);
        final Vector3d foot = ship.getWorldToShip().transformPosition(new Vector3d(x, y, z));
        return original.call(foot.x, foot.y, foot.z);
    }

    @ModifyExpressionValue(method = "getCollider", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;", remap = true),
        require = 0)
    private AABB vs$footBounds(final AABB bounds, @Local(argsOnly = true) final Entity entity) {
        final Ship ship = VSGameUtilsKt.getLoadedShipManagingPos(entity.level(), entity.getOnPos());
        return ship == null ? bounds : toMinecraft(toJOML(bounds).transform(ship.getWorldToShip()));
    }
}
