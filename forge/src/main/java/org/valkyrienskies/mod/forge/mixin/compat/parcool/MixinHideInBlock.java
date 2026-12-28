package org.valkyrienskies.mod.forge.mixin.compat.parcool;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.forge.compat.parcool.ShipGrip;
import org.valkyrienskies.mod.forge.compat.parcool.ShipHidingPlace;

@Pseudo
@Mixin(targets = "com.alrex.parcool.common.action.impl.HideInBlock", remap = false)
public abstract class MixinHideInBlock {
    @Unique private ShipHidingPlace vs$place;

    @ModifyExpressionValue(method = "canStart", at = {
        @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below()Lnet/minecraft/core/BlockPos;", remap = true),
        @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;"
            + "getBlockPosBelowThatAffectsMyMovement()Lnet/minecraft/core/BlockPos;", remap = true)
    }, require = 0)
    private BlockPos vs$diveBlock(final BlockPos pos, @Local final Player player) {
        return ShipGrip.findBlock(player.level(), player.position().subtract(0.0, 0.1, 0.0), pos);
    }

    @ModifyExpressionValue(method = "canStart", at = @At(value = "NEW",
        target = "(DDD)Lnet/minecraft/world/phys/Vec3;", ordinal = 0, remap = true), require = 0)
    private Vec3 vs$hidingPoint(final Vec3 point, @Local final Player player) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(player.level(), point);
        vs$place = ship == null ? null : new ShipHidingPlace(ship);
        return ship == null ? point : VSGameUtilsKt.toWorldCoordinates(ship, point);
    }

    @ModifyExpressionValue(method = "onStart", at = @At(value = "INVOKE",
        target = "Lcom/alrex/parcool/utilities/BufferUtil;getBlockPos", ordinal = 0), require = 0)
    private BlockPos vs$legacyHidingBlock(final BlockPos pos, @Local(argsOnly = true) final Player player) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(player.level(), pos);
        vs$place = ship == null ? null : new ShipHidingPlace(ship);
        return pos;
    }

    @ModifyArg(method = {"onStart", "onStopInLocalClient"}, at = @At(value = "INVOKE",
        target = "Lcom/alrex/parcool/common/action/BehaviorEnforcer;setMarkerEnforcePosition"),
        index = 1, require = 0)
    private Supplier<Vec3> vs$legacyMotion(final Supplier<Vec3> position) {
        return vs$place == null ? position : vs$place.follow(position);
    }

    @ModifyArg(method = {"onStartInLocalClient", "onStopInLocalClient"}, at = @At(value = "INVOKE",
        target = "Lcom/alrex/parcool/common/action/BehaviorEnforcer;setMarkerEnforcingPosition"),
        index = 1, require = 0)
    private Supplier<Vec3> vs$motion(final Supplier<Vec3> position) {
        return vs$place == null ? position : vs$place.follow(position);
    }

    @WrapOperation(method = "onWorkingTickInServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Player;setPos(DDD)V", remap = true), require = 0)
    private void vs$serverPosition(final Player player, final double x, final double y, final double z,
        final Operation<Void> original) {
        if (vs$place == null) {
            original.call(player, x, y, z);
            return;
        }
        final Vec3 point = vs$place.follow(new Vec3(x, y, z));
        original.call(player, point.x, point.y, point.z);
    }

    @Inject(method = "onStop", at = @At("RETURN"), require = 0)
    private void vs$leaveShip(final CallbackInfo ci) {
        vs$place = null;
    }
}
