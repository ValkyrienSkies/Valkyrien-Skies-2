package org.valkyrienskies.mod.forge.mixin.compat.parcool;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;

@Pseudo
@Mixin(targets = "com.alrex.parcool.common.action.impl.HangOn", remap = false)
public abstract class MixinHangOn {
    @WrapOperation(method = "getHangState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;",
        remap = true), require = 0)
    private Vec3 vs$clipHandsToShip(final Entity entity, final Vec3 motion, final AABB hands, final Level level,
        final List<VoxelShape> shapes, final Operation<Vec3> original) {
        final Vec3 clipped = EntityShipCollisionUtils.INSTANCE.adjustEntityMovementForShipCollisions(
            entity, motion, hands, level);
        return original.call(entity, clipped, hands, level, shapes);
    }

    @WrapOperation(method = "getHangState", at = @At(value = "INVOKE",
        target = "Lcom/alrex/parcool/util/BlockUtil;getBlockPos(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/core/BlockPos;"),
        require = 0)
    private BlockPos vs$findGripBlock(final Vec3 point, final Operation<BlockPos> original, @Local final Level level) {
        final BlockPos pos = original.call(point);
        if (level.isLoaded(pos) && level.getBlockState(pos).isAir()) {
            for (final Vector3d local : VSGameUtilsKt.transformToNearbyShipsAndWorld(level, point.x, point.y, point.z, 0.1)) {
                final BlockPos block = BlockPos.containing(local.x, local.y, local.z);
                if (level.isLoaded(block) && !level.getBlockState(block).isAir()) return block;
            }
        }
        return pos;
    }
}
