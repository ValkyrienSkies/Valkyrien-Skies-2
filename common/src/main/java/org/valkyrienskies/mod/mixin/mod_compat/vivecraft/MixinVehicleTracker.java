package org.valkyrienskies.mod.mixin.mod_compat.vivecraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.ShipDraggingMath;

@Pseudo
@Mixin(targets = "org.vivecraft.client_vr.gameplay.trackers.VehicleTracker", remap = false)
public abstract class MixinVehicleTracker {
    @Unique
    private VRPlayerAccessor vs$mountedRoom;
    @Unique
    private final Vector3d vs$eyeOffset = new Vector3d();

    @WrapOperation(
        method = {"onStartRiding", "activeProcess"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getYRot()F", remap = true),
        require = 0
    )
    private float vs$worldYaw(final Entity vehicle, final Operation<Float> original) {
        final float yaw = original.call(vehicle);
        final Ship ship = VSGameUtilsKt.getShipManagingPos(vehicle.level(), vehicle.position());
        return ship == null ? yaw
            : (float) ShipDraggingMath.yawToWorld(ship.getTransform().getRotation(), Math.toRadians(yaw));
    }

    @WrapOperation(
        method = "updateRiderPos",
        at = @At(value = "INVOKE",
            target = "Lorg/vivecraft/client_vr/gameplay/VRPlayer;setRoomOrigin(DDDZ)V"),
        require = 0
    )
    private void vs$mountRoom(@Coerce final Object vrPlayer, final double x, final double y, final double z,
        final boolean reset, final Operation<Void> original, @Local(argsOnly = true) final Entity vehicle) {
        final LocalPlayer rider = Minecraft.getInstance().player;
        if (rider != null && rider.getVehicle() == vehicle
            && VSGameUtilsKt.getShipMountedTo(rider) instanceof ClientShip ship) {
            final double height = rider.getEyeHeight();
            final Vector3d offset = this.vs$eyeOffset.set(0.0, height, 0.0);
            ship.getTransform().getRotation().transform(offset).sub(0.0, height, 0.0);
            this.vs$mountedRoom = (VRPlayerAccessor) vrPlayer;
            original.call(vrPlayer, x + offset.x, y + offset.y, z + offset.z, reset);
        } else {
            this.vs$mountedRoom = null;
            original.call(vrPlayer, x, y, z, reset);
        }
    }

    @Inject(method = "onStopRiding", at = @At("HEAD"), require = 0)
    private void vs$unmountRoom(final CallbackInfo ci) {
        final VRPlayerAccessor room = this.vs$mountedRoom;
        this.vs$mountedRoom = null;
        if (room == null || this.vs$eyeOffset.lengthSquared() == 0.0) return;

        final Vec3 origin = room.vs$getRoomOrigin();
        room.vs$setRoomOrigin(origin.x - this.vs$eyeOffset.x, origin.y - this.vs$eyeOffset.y,
            origin.z - this.vs$eyeOffset.z, true);
    }
}
