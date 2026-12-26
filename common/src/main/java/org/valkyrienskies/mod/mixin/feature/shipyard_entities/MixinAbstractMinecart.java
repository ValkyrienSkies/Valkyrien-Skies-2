package org.valkyrienskies.mod.mixin.feature.shipyard_entities;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.datafixers.util.Pair;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Mixin(AbstractMinecart.class)
public abstract class MixinAbstractMinecart {
    @Shadow
    private static Pair<Vec3i, Vec3i> exits(final RailShape shape) {
        throw new AssertionError();
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/phys/Vec3;add(DDD)Lnet/minecraft/world/phys/Vec3;", ordinal = 0))
    private Vec3 vs$worldGravity(final Vec3 motion, final double x, final double y, final double z,
        final Operation<Vec3> original) {
        final Entity cart = Entity.class.cast(this);
        final Ship ship = VSGameUtilsKt.getShipManaging(cart);
        if (ship == null) return original.call(motion, x, y, z);

        final Vector3d gravity = ship.getTransform().getShipToWorldRotation().transformInverse(new Vector3d(x, y, z));
        if (gravity.x * gravity.x + gravity.z * gravity.z < 1.0e-20) {
            return original.call(motion, 0.0, gravity.y, 0.0);
        }
        final var below = cart.level().getBlockState(cart.blockPosition().below());
        final var state = BaseRailBlock.isRail(below) ? below : cart.level().getBlockState(cart.blockPosition());
        if (state.getBlock() instanceof BaseRailBlock rail) {
            final var ends = exits(state.getValue(rail.getShapeProperty()));
            final int dx = ends.getSecond().getX() - ends.getFirst().getX();
            final int dz = ends.getSecond().getZ() - ends.getFirst().getZ();
            final double along = (gravity.x * dx + gravity.z * dz) / (dx * dx + dz * dz);
            gravity.set(dx * along, gravity.y, dz * along);
        }
        return original.call(motion, gravity.x, gravity.y, gravity.z);
    }

    @Redirect(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getX()D"))
    private double vs$collisionX(final Entity other) {
        return CompatUtil.INSTANCE.toSameSpaceAs(other.level(), other.position(), Entity.class.cast(this).position()).x;
    }

    @Redirect(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getZ()D"))
    private double vs$collisionZ(final Entity other) {
        return CompatUtil.INSTANCE.toSameSpaceAs(other.level(), other.position(), Entity.class.cast(this).position()).z;
    }

    @WrapOperation(method = {"push(Lnet/minecraft/world/entity/Entity;)V", "moveAlongTrack"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 vs$incomingMotion(final Entity other, final Operation<Vec3> original) {
        return vs$convertMotion(original.call(other), other, Entity.class.cast(this));
    }

    @WrapOperation(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void vs$outgoingMotion(final Entity other, final Vec3 motion, final Operation<Void> original) {
        original.call(other, vs$convertMotion(motion, Entity.class.cast(this), other));
    }

    @WrapOperation(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;push(DDD)V"))
    private void vs$pushOther(final Entity other, final double x, final double y, final double z,
        final Operation<Void> original) {
        final Vec3 push = vs$convertMotion(new Vec3(x, y, z), Entity.class.cast(this), other);
        original.call(other, push.x, push.y, push.z);
    }

    @Unique
    private static Vec3 vs$convertMotion(final Vec3 motion, final Entity source, final Entity target) {
        final Ship from = VSGameUtilsKt.getShipManaging(source);
        final Ship to = VSGameUtilsKt.getShipManaging(target);
        if (from == to) return motion;
        final Vector3d direction = VectorConversionsMCKt.toJOML(motion);
        if (from != null) from.getShipToWorld().transformDirection(direction);
        if (to != null) to.getWorldToShip().transformDirection(direction);
        return VectorConversionsMCKt.toMinecraft(direction);
    }
}
