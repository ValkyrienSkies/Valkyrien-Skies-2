package org.valkyrienskies.mod.common.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

class ShipyardEntityQueryContextTest {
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
