package org.valkyrienskies.mod.common.util;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

public final class ShipExplosionForce {
    private ShipExplosionForce() {
    }

    @Nullable
    public static Vector3d atWorldHit(final Vec3 origin, final Vec3 hit, final double radius, final double strength) {
        final double dx = hit.x - origin.x;
        final double dy = hit.y - origin.y;
        final double dz = hit.z - origin.z;
        final double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1.0e-9 || distance >= radius * 2.0) return null;
        final double scale = strength * (1.0 - distance / (radius * 2.0)) / distance;
        final Vector3d force = new Vector3d(dx * scale, dy * scale, dz * scale);
        return force.isFinite() ? force : null;
    }
}
