package org.valkyrienskies.mod.mixin.feature.piston_ship_push;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.util.PistonEntityPush;
import org.valkyrienskies.mod.common.util.PistonShipPush;
import org.valkyrienskies.mod.common.util.PistonSweep;

@Mixin(PistonMovingBlockEntity.class)
public class MixinPistonMovingBlockEntity {
    @WrapOperation(method = "moveCollidedEntities", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private static List<Entity> vs$pistonCandidates(final Level level, final Entity excluded, final AABB bounds,
        final Operation<List<Entity>> original, @Local(argsOnly = true) final BlockPos pos) {
        return PistonEntityPush.candidates(level, pos, bounds, original.call(level, excluded, bounds));
    }

    @WrapOperation(method = {"moveCollidedEntities", "fixEntityWithinPistonBase"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;"))
    private static AABB vs$pistonBounds(final Entity entity, final Operation<AABB> original,
        @Local(argsOnly = true) final BlockPos pos) {
        return PistonEntityPush.localBounds(entity, pos, original.call(entity));
    }

    @WrapOperation(method = "moveCollidedEntities", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(DDD)V"))
    private static void vs$slimeVelocity(final Entity entity, final double x, final double y, final double z,
        final Operation<Void> original, @Local(argsOnly = true) final BlockPos pos,
        @Local(argsOnly = true) final PistonMovingBlockEntity piston) {
        final Ship ship = PistonEntityPush.source(entity, pos);
        if (ship == null) {
            original.call(entity, x, y, z);
            return;
        }
        final Vec3 velocity = PistonEntityPush.slimeVelocity(ship, piston.getMovementDirection(), entity.getDeltaMovement());
        original.call(entity, velocity.x, velocity.y, velocity.z);
    }

    @ModifyExpressionValue(method = "matchesStickyCritera", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;onGround()Z"))
    private static boolean vs$honeyContact(final boolean grounded, @Local(argsOnly = true) final Entity entity,
        @Local(argsOnly = true) final BlockPos pos, @Local(argsOnly = true) final AABB bounds,
        @Share("honeyPosition") final LocalRef<Vec3> position) {
        if (!grounded) return false;
        final Ship ship = PistonEntityPush.source(entity, pos);
        if (ship == null) return true;
        if (!new PistonSweep(bounds, ship.getShipToWorld()).intersects(entity.getBoundingBox())) return false;
        position.set(CompatUtil.INSTANCE.toSameSpaceAs(entity.level(), entity.position(), ship));
        return true;
    }

    @ModifyExpressionValue(method = "matchesStickyCritera", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getX()D"))
    private static double vs$honeyX(final double x, @Share("honeyPosition") final LocalRef<Vec3> position) {
        return position.get() == null ? x : position.get().x;
    }

    @ModifyExpressionValue(method = "matchesStickyCritera", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getZ()D"))
    private static double vs$honeyZ(final double z, @Share("honeyPosition") final LocalRef<Vec3> position) {
        return position.get() == null ? z : position.get().z;
    }

    @WrapOperation(method = {"moveCollidedEntities", "moveStuckEntities", "fixEntityWithinPistonBase"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/piston/PistonMovingBlockEntity;moveEntityByPiston(Lnet/minecraft/core/Direction;Lnet/minecraft/world/entity/Entity;DLnet/minecraft/core/Direction;)V"))
    private static void vs$moveWithPiston(final Direction facing, final Entity entity, final double amount,
        final Direction movement, final Operation<Void> original, @Local(argsOnly = true) final BlockPos pos) {
        final Ship ship = PistonEntityPush.source(entity, pos);
        if (ship == null) {
            original.call(facing, entity, amount, movement);
            return;
        }
        PistonEntityPush.withShip(entity, ship, () -> original.call(facing, entity, amount, movement));
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private static void vs$pushShips(Level level, BlockPos blockPos, BlockState blockState,
                                     PistonMovingBlockEntity blockEntity, CallbackInfo ci) {
        if (!(level instanceof ServerLevel serverLevel)) return;
        PistonShipPush.applyPushForces(serverLevel, blockPos, blockEntity);
    }
}
