package org.valkyrienskies.mod.mixin.mod_compat.create_big_cannons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.CannonCameraAngles;
import org.valkyrienskies.mod.client.IVSCamera;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "rbasamoyai.createbigcannons.CBCClientCommon", remap = false)
public abstract class MixinCBCClientCommon {

    @ModifyArg(
        method = "onCameraSetup",
        at = @At(value = "INVOKE", target = "Lrbasamoyai/createbigcannons/mixin/client/CameraAccessor;"
            + "callSetPosition"),
        require = 0
    )
    private static Vec3 vs$worldCameraPosition(final Vec3 pos) {
        return VSGameUtilsKt.toWorldRenderCoordinates(Minecraft.getInstance().level, pos);
    }

    @WrapOperation(
        method = "onCameraSetup",
        at = @At(value = "INVOKE", target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V"),
        require = 0
    )
    private static void vs$mountedCannonAngles(final Consumer<?> setter, final Object angle,
        final Operation<Void> original, final Camera camera,
        @Local(argsOnly = true, ordinal = 0) final Consumer<Float> setYaw,
        @Local(argsOnly = true, ordinal = 1) final Consumer<Float> setPitch,
        @Local(argsOnly = true, ordinal = 2) final Consumer<Float> setRoll,
        @Share("cannonYaw") final LocalRef<Float> cannonYaw) {
        if (!(VSGameUtilsKt.getShipMountedTo(camera.getEntity()) instanceof ClientShip ship)) {
            original.call(setter, angle);
        } else if (setter == setYaw) {
            cannonYaw.set((Float) angle);
        } else if (setter == setPitch) {
            final Quaterniondc rotation = ship.getRenderTransform().getRotation();
            final Vector3d local = rotation.transformInverse(new Vector3d(camera.getLookVector()));
            final double yaw = cannonYaw.get() == null ? Math.toDegrees(Math.atan2(-local.x, local.z)) : cannonYaw.get();
            final CannonCameraAngles angles = CannonCameraAngles.toWorld(rotation, yaw, (Float) angle, camera.getYRot());
            setYaw.accept(angles.yaw());
            setPitch.accept(angles.pitch());
            setRoll.accept(angles.roll() - ((IVSCamera) camera).getZrot());
        }
    }
}
