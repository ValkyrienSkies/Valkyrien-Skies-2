package org.valkyrienskies.mod.mixin.feature.seat_movement;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.entity.ShipMountingEntity;
import org.valkyrienskies.mod.common.entity.handling.VSEntityManager;

/**
 * A rider of a ship seat is placed by the seat at the end of every tick, so any self-applied movement in between is
 * thrown away again — which shows up as the rider jittering towards the held movement key. Skip the movement half of
 * travel entirely while seated; the animation update at its tail still runs.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity extends Entity {
    protected MixinLivingEntity(final EntityType<?> type, final Level level) {
        super(type, level);
    }

    @Unique
    private boolean vs$onShipSeat() {
        final Entity vehicle = getVehicle();
        return vehicle instanceof ShipMountingEntity || (vehicle != null && VSEntityManager.INSTANCE.isShipyardSeat(vehicle));
    }

    @Inject(method = "rideTick", at = @At("HEAD"))
    private void vs$clearSeatedGround(final CallbackInfo ci) {
        if (onGround() && vs$onShipSeat()) setOnGround(false);
    }

    @WrapOperation(
        method = "travel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;isControlledByLocalInstance()Z"
        )
    )
    private boolean vs$dontMoveWhileSeatedOnShip(final LivingEntity self,
        final Operation<Boolean> isControlledByLocalInstance) {
        if (vs$onShipSeat()) {
            if (onGround()) setOnGround(false);
            tryCheckInsideBlocks();
            return false;
        }
        return isControlledByLocalInstance.call(self);
    }
}
