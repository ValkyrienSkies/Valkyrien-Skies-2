package org.valkyrienskies.mod.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Camera;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.primitives.AABBi;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.IVSCamera;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;
import org.valkyrienskies.mod.mixinducks.client.player.LocalPlayerDuck;
import org.valkyrienskies.mod.mixinducks.mod_compat.vivecraft.XRCameraDuck;

@Mixin(Camera.class)
public abstract class MixinCamera implements IVSCamera {
    // region Shadow
    @Shadow
    private boolean initialized;
    @Shadow
    private BlockGetter level;
    @Shadow
    private Entity entity;
    @Shadow
    @Final
    private Vector3f forwards;
    @Shadow
    @Final
    private Vector3f up;
    @Shadow
    @Final
    private Vector3f left;
    @Shadow
    private float xRot;
    @Shadow
    private float yRot;

    @Unique
    private float vs$zRot;

    @Shadow
    @Final
    private Quaternionf rotation;
    @Shadow
    private boolean detached;
    @Shadow
    private float eyeHeight;
    @Shadow
    private float eyeHeightOld;
    @Shadow
    private Vec3 position;
    @Shadow
    private BlockPos.MutableBlockPos blockPosition;

    @Shadow
    protected abstract double getMaxZoom(double startingDistance);

    @Shadow
    protected abstract void move(double distanceOffset, double verticalOffset, double horizontalOffset);

    @Shadow
    protected abstract void setPosition(double x, double y, double z);
    // endregion

    /**
     * @author Bunting_chj
     * @reason This Injection will modify the Camera position to transform the eye offset with the ship player is mounted on.
     *  Funny thing that original code doesn't utilize getEyePosition().
     */
    @WrapOperation(
        method = "setup",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V")
    )
    private void setPosition(Camera camera, double d, double e, double f, Operation<Void> original,
        @Local(argsOnly = true) float partialTicks){
        if(VSGameUtilsKt.getShipMountedTo(this.entity) instanceof ClientShip ship) {
            double eyeHeight = Mth.lerp(partialTicks, this.eyeHeightOld, this.eyeHeight);
            Vector3d eyeOffset = ship.getRenderTransform().getRotation().transform(new Vector3d(0, eyeHeight, 0));
            original.call(camera, d + eyeOffset.x, e - eyeHeight + eyeOffset.y, f + eyeOffset.z);
        }
        else original.call(camera, d, e, f);
    }

    // Ordinal 2 is the sleeping view; the bed's facing is ship-local
    @WrapOperation(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setRotation(FF)V", ordinal = 2))
    private void vs$turnSleepingView(final Camera camera, final float yaw, final float pitch, final Operation<Void> original) {
        if (!(VSGameUtilsKt.getShipMountedTo(this.entity) instanceof ClientShip ship)) {
            original.call(camera, yaw, pitch);
            return;
        }
        final Vector3d look = ship.getRenderTransform().getShipToWorldRotation()
            .transform(VectorConversionsMCKt.toJOML(Vec3.directionFromRotation(pitch, yaw)));
        original.call(camera, (float) Math.toDegrees(Math.atan2(-look.x, look.z)), (float) Math.toDegrees(Math.asin(Mth.clamp(-look.y, -1.0, 1.0))));
    }

    @Override
    public void setupWithShipMounted(final @NotNull BlockGetter level, final @NotNull Entity renderViewEntity,
        final boolean thirdPerson, final boolean thirdPersonReverse, final float partialTicks,
        final @NotNull ClientShip shipMountedTo, final @NotNull Vector3dc inShipPlayerPosition) {
        this.initialized = true;
        this.level = level;
        this.entity = renderViewEntity;
        this.detached = thirdPerson;
        if (thirdPerson) {

            final AABBi boundingBox = (AABBi) shipMountedTo.getShipVoxelAABB();

            double dist = ((boundingBox.lengthX() + boundingBox.lengthY() + boundingBox.lengthZ()) / 3.0) * 1.5;

            dist = dist > 4 ? dist : 4;

            if (this.level instanceof Level) {
                this.move(-this.getMaxZoomIgnoringMountedShip((Level) this.level, 4.0 * (dist / 4.0), shipMountedTo),
                    0.0, 0.0);
            } else {
                this.move(-this.getMaxZoom(4.0 * (dist / 4.0)), 0.0, 0.0);
            }
        }
    }

    @Inject(method = "setRotation", at = @At("TAIL"))
    private void vs$applyMountedRoll(final float yaw, final float pitch, final CallbackInfo ci) {
        if (this.entity == null || (this instanceof XRCameraDuck camera && camera.vs$isXRPass())
            || !(VSGameUtilsKt.getShipMountedTo(this.entity) instanceof ClientShip ship)) {
            this.vs$zRot = 0.0F;
            return;
        }

        final Vector3d shipUp = ship.getRenderTransform().getRotation().transform(new Vector3d(0.0, 1.0, 0.0));
        if (this.entity instanceof LocalPlayerDuck player && player.vs$getMountedCameraRotation().isMounted()) {
            player.vs$getMountedCameraRotation().getRotation().transform(shipUp.set(0.0, 1.0, 0.0));
        }
        final double up = shipUp.dot(this.up.x(), this.up.y(), this.up.z());
        final double left = shipUp.dot(this.left.x(), this.left.y(), this.left.z());
        if (up * up + left * left > 1.0E-12) {
            this.vs$zRot = (float) Math.toDegrees(Math.atan2(-left, up));
        }
        this.setRotationVS(yaw, pitch, this.vs$zRot);
    }

    /**
     * When in third person, do not block the camera on the ship the player is mounted to
     */
    @Unique
    private double getMaxZoomIgnoringMountedShip(final Level level, double maxZoom,
        final @NotNull ClientShip toIgnore) {
        for (int i = 0; i < 8; ++i) {
            float f = (float) ((i & 1) * 2 - 1);
            float g = (float) ((i >> 1 & 1) * 2 - 1);
            float h = (float) ((i >> 2 & 1) * 2 - 1);
            f *= 0.1F;
            g *= 0.1F;
            h *= 0.1F;
            final Vec3 vec3 = this.position.add(f, g, h);
            final Vec3 vec32 =
                new Vec3(this.position.x - (double) this.forwards.x() * maxZoom + (double) f + (double) h,
                    this.position.y - (double) this.forwards.y() * maxZoom + (double) g,
                    this.position.z - (double) this.forwards.z() * maxZoom + (double) h);
            final HitResult hitResult = RaycastUtilsKt.clipIncludeShips(level,
                new ClipContext(vec3, vec32, Block.VISUAL, Fluid.NONE, this.entity), true, toIgnore.getId());
            if (hitResult.getType() != Type.MISS) {
                final double e = hitResult.getLocation().distanceTo(this.position);
                if (e < maxZoom) {
                    maxZoom = e;
                }
            }
        }

        return maxZoom;
    }

    @Override
    public void setRotationVS(float yaw, float pitch, float roll) {
        this.xRot = pitch;
        this.yRot = yaw;
        this.vs$zRot = roll;
        this.rotation.rotationYXZ(-yaw * ((float)Math.PI / 180), pitch * ((float)Math.PI / 180), roll * ((float)Math.PI / 180));
        this.forwards.set(0.0f, 0.0f, 1.0f).rotate(this.rotation);
        this.up.set(0.0f, 1.0f, 0.0f).rotate(this.rotation);
        this.left.set(1.0f, 0.0f, 0.0f).rotate(this.rotation);
    }

    @Override
    public void setPositionVS(Vec3 position) {
        this.position = position;
        this.blockPosition.set(position.x, position.y, position.z);
    }

    @Override
    public float getZrot() {
        return vs$zRot;
    }
}
