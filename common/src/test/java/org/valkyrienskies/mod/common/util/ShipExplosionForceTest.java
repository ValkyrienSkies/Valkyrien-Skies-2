package org.valkyrienskies.mod.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class ShipExplosionForceTest {
    @Test
    void impulsePointsOutwardAndFallsOffInWorldSpace() {
        final Vec3 origin = new Vec3(110.25, 70, -3.75);
        assertEquals(new Vector3d(6, 8, 0), ShipExplosionForce.atWorldHit(origin, origin.add(3, 4, 0), 5, 20));
        assertEquals(new Vector3d(-15, 0, 0), ShipExplosionForce.atWorldHit(origin, origin.add(-2.5, 0, 0), 5, 20));
        assertNull(ShipExplosionForce.atWorldHit(origin, origin, 5, 20));
        assertNull(ShipExplosionForce.atWorldHit(origin, origin.add(0, 10, 0), 5, 20));
        assertNull(ShipExplosionForce.atWorldHit(origin, new Vec3(-28669952, 128, 12290048), 5, 20));
        assertNull(ShipExplosionForce.atWorldHit(origin, origin.add(Double.NaN, 0, 0), 5, 20));
    }
}
