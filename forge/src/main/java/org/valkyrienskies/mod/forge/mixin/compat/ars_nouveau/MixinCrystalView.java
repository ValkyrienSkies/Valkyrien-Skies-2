package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.IVSCamera;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.forge.compat.ars_nouveau.ShipCrystalCamera;

@Mixin(Camera.class)
public abstract class MixinCrystalView {
    @Shadow private float eyeHeight;
    @Shadow private float eyeHeightOld;

    @Inject(method = "setup", at = @At("RETURN"))
    private void vs$renderCrystalView(final BlockGetter level, final Entity entity, final boolean detached,
        final boolean reverse, final float partialTick, final CallbackInfo ci) {
        if (!(entity instanceof ShipCrystalCamera crystal) || detached) return;
        final Vec2 view = crystal.vs$view();
        final Vec3 center = crystal.vs$crystalCenter();
        if (view == null || center == null
            || !(VSGameUtilsKt.getShipManagingPos(entity.level(), center) instanceof ClientShip ship)) return;

        final var transform = ship.getRenderTransform();
        final Vector3d position = transform.getShipToWorld().transformPosition(new Vector3d(center.x, center.y, center.z));
        final Vector3d angles = new Quaterniond(transform.getRotation())
            .rotateYXZ(-Math.toRadians(view.y), Math.toRadians(view.x), 0.0).getEulerAnglesYXZ(new Vector3d());
        final IVSCamera camera = (IVSCamera) this;
        camera.setPositionVS(new Vec3(position.x, position.y + Mth.lerp(partialTick, eyeHeightOld, eyeHeight), position.z));
        camera.setRotationVS((float) -Math.toDegrees(angles.y), (float) Math.toDegrees(angles.x),
            (float) Math.toDegrees(angles.z));
    }
}
