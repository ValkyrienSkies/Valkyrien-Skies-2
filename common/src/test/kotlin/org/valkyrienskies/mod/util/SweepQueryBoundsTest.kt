package org.valkyrienskies.mod.util

import net.minecraft.core.SectionPos
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class SweepQueryBoundsTest {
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
