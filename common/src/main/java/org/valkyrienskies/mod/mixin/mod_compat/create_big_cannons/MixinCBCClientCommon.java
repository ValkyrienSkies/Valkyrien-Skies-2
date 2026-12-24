package org.valkyrienskies.mod.mixin.mod_compat.create_big_cannons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "rbasamoyai.createbigcannons.CBCClientCommon", remap = false)
public abstract class MixinCBCClientCommon {

    @ModifyArg(
        method = "onCameraSetup",
        at = @At(value = "INVOKE", target = "Lrbasamoyai/createbigcannons/mixin/client/CameraAccessor;"
            + "callSetPosition(Lnet/minecraft/world/phys/Vec3;)V"),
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
    private static void vs$keepMountedView(final Consumer<?> setter, final Object angle,
        final Operation<Void> original, final Camera camera) {
        if (VSGameUtilsKt.getShipMountedTo(camera.getEntity()) == null) {
            original.call(setter, angle);
        }
    }
}
