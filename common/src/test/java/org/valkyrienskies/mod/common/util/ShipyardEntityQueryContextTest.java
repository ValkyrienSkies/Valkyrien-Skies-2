package org.valkyrienskies.mod.common.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.primitives.AABBd;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.mod.common.util.ShipyardEntityQueryContext.ProjectedBox;

class ShipyardEntityQueryContextTest {
    @Test
    void projectedQueriesKeepTouchingPaintingsSeparateOnTheSourceShip() {
        final AABB panel = new AABB(0, 0, 0, 1, 1, 0.0625);
        final AABB neighbor = panel.move(1, 0, 0);
        final Matrix4d transform = new Matrix4d().translation(12, 8, 4).rotateY(Math.toRadians(10));
        final AABBd world = new AABBd(0, 0, 0, 1, 1, 0.0625).transform(transform);
        final ProjectedBox projected = new ProjectedBox(61, panel, world);
        assertTrue(projected.contains(12.1, 8.5, 4));
        assertTrue(world.transform(transform.invert()).maxX() > neighbor.minX);
        assertSame(panel, projected.localBounds(61));
        assertFalse(projected.localBounds(61).intersects(neighbor));
        assertTrue(projected.localBounds(61).intersects(neighbor.move(-0.001, 0, 0)));
        assertNull(projected.localBounds(62));
    }

    @Test
    void onlyWholeWorldBoundsCanBypassShipTransforms() {
        final double inf = Double.POSITIVE_INFINITY;
        final double max = Double.MAX_VALUE;
        assertTrue(ShipyardEntityQueryContext.isUnbounded(new AABB(-inf, -inf, -inf, inf, inf, inf)));
        assertTrue(ShipyardEntityQueryContext.isUnbounded(new AABB(-max, -max, -max, max, max, max)));
        assertFalse(ShipyardEntityQueryContext.isUnbounded(new AABB(-inf, 0, -inf, inf, inf, inf)));
        assertFalse(ShipyardEntityQueryContext.isUnbounded(new AABB(-inf, -inf, -inf, inf, Double.NaN, inf)));
        assertFalse(ShipyardEntityQueryContext.isUnbounded(new AABB(-800, -800, -800, 800, 800, 800)));
    }
}
