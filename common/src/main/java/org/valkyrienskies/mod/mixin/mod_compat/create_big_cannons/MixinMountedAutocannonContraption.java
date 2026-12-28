package org.valkyrienskies.mod.mixin.mod_compat.create_big_cannons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Pseudo
@Mixin(targets = "rbasamoyai.createbigcannons.cannon_control.contraption.MountedAutocannonContraption", remap = false)
public abstract class MixinMountedAutocannonContraption {

    @WrapOperation(
        method = "tick",
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;yRotO:F",
            opcode = Opcodes.GETFIELD, remap = true),
        require = 0
    )
    private float vs$localYaw(final Entity rider, final Operation<Float> original) {
        final Vector3d look = vs$localLook(rider);
        return look == null ? original.call(rider) : (float) Math.toDegrees(Math.atan2(-look.x, look.z));
    }

    @WrapOperation(
        method = "tick",
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;xRotO:F",
            opcode = Opcodes.GETFIELD, remap = true),
        require = 0
    )
    private float vs$localPitch(final Entity rider, final Operation<Float> original) {
        final Vector3d look = vs$localLook(rider);
        return look == null ? original.call(rider)
            : (float) Math.toDegrees(Math.atan2(-look.y, Math.hypot(look.x, look.z)));
    }

    @Unique
    private static Vector3d vs$localLook(final Entity rider) {
        final Entity vehicle = rider.getVehicle();
        if (vehicle == null) return null;
        final Ship ship = VSGameUtilsKt.getShipManagingPos(rider.level(), vehicle.position());
        if (ship == null) return null;
        final Vector3d look = VectorConversionsMCKt.toJOML(Vec3.directionFromRotation(rider.xRotO, rider.yRotO));
        return ship.getTransform().getShipToWorldRotation().transformInverse(look);
    }
}
