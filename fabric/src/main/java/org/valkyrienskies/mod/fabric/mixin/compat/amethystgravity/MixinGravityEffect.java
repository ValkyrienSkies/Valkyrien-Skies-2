package org.valkyrienskies.mod.fabric.mixin.compat.amethystgravity;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.PistonSweep;

@Pseudo
@Mixin(targets = "dev.enjarai.amethystgravity.gravity.GravityEffect", remap = false)
public abstract class MixinGravityEffect {
    @ModifyExpressionValue(method = {"applyGravityEffectToPlayers", "applyGravityEffectToEntities"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(D)Lnet/minecraft/world/phys/AABB;", remap = true),
        require = 0)
    private static AABB vs$searchArea(final AABB area, @Local(argsOnly = true) final Level level,
        @Local(argsOnly = true) final AABB field, @Share("field") final LocalRef<PistonSweep> bounds) {
        final var ship = VSGameUtilsKt.getShipManagingPos(level, field.getCenter());
        if (ship == null) return area;
        bounds.set(new PistonSweep(field, ship.getShipToWorld()));
        return VSGameUtilsKt.transformAabbToWorld(level, area);
    }

    @ModifyExpressionValue(method = {"applyGravityEffectToPlayers", "applyGravityEffectToEntities"},
        at = @At(value = "INVOKE",
            target = "Ldev/enjarai/amethystgravity/gravity/GravityEffect;getGravityOrigin"),
        require = 0)
    private static Vec3 vs$relativeOrigin(final Vec3 origin, @Local(argsOnly = true) final Level level,
        @Local(argsOnly = true) final AABB field, @Share("field") final LocalRef<PistonSweep> bounds) {
        return bounds.get() == null ? origin : CompatUtil.INSTANCE.toSameSpaceAs(level, origin, field.getCenter());
    }

    @ModifyArg(method = {"applyGravityEffectToPlayers", "applyGravityEffectToEntities"},
        at = @At(value = "INVOKE", target = "Ldev/enjarai/amethystgravity/gravity/GravityEffect;<init>"),
        index = 0, require = 0)
    private static Direction vs$worldGravity(final Direction direction, @Local(argsOnly = true) final Level level,
        @Local(argsOnly = true) final AABB field, @Share("field") final LocalRef<PistonSweep> bounds) {
        if (bounds.get() == null) return direction;
        final var ship = VSGameUtilsKt.getShipManagingPos(level, field.getCenter());
        if (ship == null) return direction;
        final Vector3d axis = new Vector3d(direction.getStepX(), direction.getStepY(), direction.getStepZ());
        ship.getShipToWorld().transformDirection(axis);
        return Direction.getNearest(axis.x, axis.y, axis.z);
    }

    @WrapOperation(method = {"applyGravityEffectToPlayers", "applyGravityEffectToEntities"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;intersects(Lnet/minecraft/world/phys/AABB;)Z", remap = true),
        require = 0)
    private static boolean vs$insideField(final AABB field, final AABB entity, final Operation<Boolean> original,
        @Share("field") final LocalRef<PistonSweep> bounds) {
        return bounds.get() == null ? original.call(field, entity) : bounds.get().intersects(entity);
    }
}
