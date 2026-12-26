package org.valkyrienskies.mod.util

import net.minecraft.core.SectionPos
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import org.joml.primitives.AABBd
import org.joml.primitives.AABBi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class SweepQueryBoundsTest {
    @Test fun `a small ship only scans its hull and the blocks reached by overhanging shapes`() {
        val hull = AABBi(-28000005, 128, 12000000, -27999994, 129, 12000011)
        val query = AABB(-28001000.0, 128.5, 11999000.0, -27999000.0, 1928.5, 12001000.0)
        val clipped = BugFixUtil.shipCollisionBounds(query, hull)
        assertEquals(AABB(-28000006.0, 128.5, 11999999.0, -27999993.0, 130.0, 12000012.0), clipped)
        val fence = AABB(-28000000.0, 129.25, 12000002.0, -27999999.5, 129.5, 12000002.5)
        assertSame(fence, BugFixUtil.shipCollisionBounds(fence, hull))
        assertNull(BugFixUtil.shipCollisionBounds(fence.move(0.0, 2.0, 0.0), hull))
        assertNull(BugFixUtil.shipCollisionBounds(query, null))
    }

    @Test fun `oversized queries can recover a small hull without introducing a multimillion block scan`() {
        val area = AABBd(-200.0, -425.0, -200.0, 200.0, 425.0, 200.0)
        assertNull(BugFixUtil.shipCollisionBounds(area, AABBi(-150, -50, -150, 150, 50, 150)))
        assertEquals(AABB(-5.0, -2.0, -5.0, 5.0, 2.0, 5.0),
            BugFixUtil.shipCollisionBounds(area, AABBi(-4, -1, -4, 4, 1, 4)))
    }

    @Test fun `skip the section where the signed X key wraps`() {
        val section = (1 shl 21) - 1
        assertEquals(9223367638808264704L, SectionPos.asLong(section, 0, 0))
        assertEquals(Long.MIN_VALUE, SectionPos.asLong(section + 1, 0, 0))
        val x = (section shl 4).toDouble()
        assertNull(BugFixUtil.sweepQueryBounds(AABB(x, 64.0, 0.0, x + 1, 65.0, 1.0)))
        assertNull(BugFixUtil.sweepQueryBounds(AABB(-x, 64.0, 0.0, -x + 1, 65.0, 1.0)))
    }

    @Test fun `retain the playable portion of the sweep at either border`() {
        val edge = Level.MAX_LEVEL_SIZE.toDouble()
        val area = AABB(edge - 2, -60.0, -edge - 4, edge + 4, 600.0, -edge + 2)
        val clipped = AABB(edge - 2, -60.0, -edge, edge, 600.0, -edge + 2)
        assertEquals(clipped, BugFixUtil.sweepQueryBounds(area))
        assertSame(clipped, BugFixUtil.sweepQueryBounds(clipped))
    }

    @Test fun `invalid and oversized sweeps never reach the entity index`() {
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1e8)) {
            assertNull(BugFixUtil.sweepQueryBounds(AABB(0.0, 0.0, 0.0, 2.0, value, 2.0)))
        }
    }
}
