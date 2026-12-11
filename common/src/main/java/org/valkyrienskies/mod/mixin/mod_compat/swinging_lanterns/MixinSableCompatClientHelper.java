package org.valkyrienskies.mod.mixin.mod_compat.swinging_lanterns;

/*
 * Swinging lanterns on 1.21.1 already contains code for being compatible with Sable,
 * So we can mixin it, intercept the compat method calls, and change it to doing
 * Valkyrien Skies compat as well. However, this doesn't work on 1.20.1.
 * I've left this mixin here as it is a much cleaner solution than MixinSwingingLanternRenderer,
 * and can be swapped out once on 1.21.1
 */

/*
import dev.rilith.swinginglanterns.client.util.SableCompatClientHelper;
import dev.rilith.swinginglanterns.client.util.SableCompatClientHelper.FrameSample;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.compat.swinging_lanterns.VSPoseTransform;

@Mixin(value = SableCompatClientHelper.class, remap = false)
public class MixinSableCompatClientHelper {

    // isAvailable would normally check whether Sable companion is present
    // Since we know VS is installed if this mixin is running, we set it to
    // always true
    @Inject(
        method = "isAvailable",
        at = @At("HEAD"),
        cancellable = true
    )
    private static void injectAvailable(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(true);
        cir.cancel();
    }

    @Inject(
        method = "sampleFrame",
        at = @At("HEAD"),
        cancellable = true
    )
    private static void injectFrame(Object blockEntity, double localX, double localY, double localZ, float partialTick,
        CallbackInfoReturnable<FrameSample> cir) {
        if (!(blockEntity instanceof BlockEntity be)) return;

        Level level = be.getLevel();
        Ship ship = VSGameUtilsKt.getShipManagingPos(level, be.getBlockPos());
        if (ship == null) return;

        ShipTransform pose = ship.getTransform();

        Vec3 worldPosition = VectorConversionsMCKt.toMinecraft(pose.getShipToWorld().transformPosition(localX, localY, localZ, new Vector3d()));

        cir.setReturnValue(new FrameSample(
            worldPosition,
            vs$readLocalVelocity(ship, localX, localY, localZ),
            vs$readLocalSpin(ship),
            vs$readLocalGravity(pose),
            new VSPoseTransform(pose),
            true
        ));
        cir.cancel();
    }

    @Unique
    private static Vec3 vs$readLocalGravity(ShipTransform pose) {
        Vector3d down = new Vector3d(0.0, -1.0, 0.0);

        pose.getShipToWorldRotation().transformInverse(down);

        double length = down.length();
        if (length > 1.0E-6) {
            down = down.mul(1.0 / length);
        }

        return VectorConversionsMCKt.toMinecraft(down);
    }

    @Unique
    private static Vec3 vs$readLocalSpin(Ship ship) {
        Vector3d spin = new Vector3d(ship.getAngularVelocity());
        if (spin.x == 0.0 && spin.y == 0.0 && spin.z == 0.0) {
            return Vec3.ZERO;
        }

        // rad/s to rad/t
        spin.mul(0.05);

        ship.getTransform().getShipToWorldRotation().transformInverse(spin);

        return new Vec3(spin.x, spin.y, spin.z);
    }

    @Unique
    private static Vec3 vs$readLocalVelocity(Ship ship, double localX, double localY, double localZ) {
        Matrix4dc shipToWorld = ship.getShipToWorld();
        Matrix4dc worldToShip = ship.getWorldToShip();

        // both world space
        Vector3d worldPoint = shipToWorld.transformPosition(new Vector3d(localX, localY, localZ));
        Vector3d worldCom = new Vector3d(ship.getTransform().getPosition());

        // offset from the pos to the com
        Vector3d r = worldPoint.sub(worldCom, new Vector3d());

        // Add rotational velocity to linear velocity
        Vector3d velocity = new Vector3d(ship.getOmega()).cross(r).add(ship.getVelocity());

        // m/s to m/t
        velocity.mul(0.05);

        worldToShip.transformDirection(velocity);

        return new Vec3(velocity.x, velocity.y, velocity.z);
    }
}
*/
