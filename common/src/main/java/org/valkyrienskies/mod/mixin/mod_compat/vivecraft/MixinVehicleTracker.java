package org.valkyrienskies.mod.mixin.mod_compat.vivecraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "org.vivecraft.client_vr.gameplay.trackers.VehicleTracker", remap = false)
public abstract class MixinVehicleTracker {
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
            final Vector3d eye = ship.getTransform().getRotation().transform(new Vector3d(0.0, height, 0.0));
            original.call(vrPlayer, x + eye.x, y + eye.y - height, z + eye.z, reset);
        } else {
            original.call(vrPlayer, x, y, z, reset);
        }
    }
}
