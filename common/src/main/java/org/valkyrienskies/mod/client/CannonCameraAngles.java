package org.valkyrienskies.mod.client;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

public record CannonCameraAngles(float yaw, float pitch, float roll) {
    public static CannonCameraAngles toWorld(final Quaterniondc ship, final double localYaw,
        final float localPitch, final float fallbackYaw) {
        final Quaterniond view = new Quaterniond(ship)
            .rotateY(Math.toRadians(-localYaw)).rotateX(Math.toRadians(localPitch));
        final Vector3d forward = view.transformPositiveZ(new Vector3d());
        final Vector3d up = view.transformPositiveY(new Vector3d());
        final double horizontal = Math.hypot(forward.x, forward.z);
        final double yaw = horizontal < 1e-6 ? Math.toRadians(fallbackYaw) : Math.atan2(-forward.x, forward.z);
        final double pitch = Math.atan2(-forward.y, horizontal);
        new Quaterniond().rotationYXZ(-yaw, pitch, 0.0).transformInverse(up);
        return new CannonCameraAngles((float) Math.toDegrees(yaw), (float) Math.toDegrees(pitch),
            (float) Math.toDegrees(Math.atan2(-up.x, up.y)));
    }
}
