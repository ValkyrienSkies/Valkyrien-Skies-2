package org.valkyrienskies.mod.common.world

import org.joml.primitives.AABBi
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.common.world.ChunkManagement.columnMayContainShipBlocks

class ShipChunkBoundsTest {
    @Test
    fun bothHullColumnsAreRequiredAcrossTheShipyardBoundary() {
        val bounds = AABBi(-28653570, 128, 12290047, -28653565, 129, 12290048)
        assertTrue(columnMayContainShipBlocks(-1790849, 768127, bounds))
        assertTrue(columnMayContainShipBlocks(-1790848, 768127, bounds))
        assertFalse(columnMayContainShipBlocks(-1790850, 768127, bounds))
        assertFalse(columnMayContainShipBlocks(-1790847, 768127, bounds))
        assertFalse(columnMayContainShipBlocks(-1790849, 768128, bounds))
        assertFalse(columnMayContainShipBlocks(-1790848, 768126, bounds))
    }

    @Test
    fun missingBoundsRequireEveryActiveColumn() {
        assertTrue(columnMayContainShipBlocks(-1790847, 768127, null))
    }

    @Test
    fun maximumIsExclusiveAtChunkEdges() {
        val bounds = AABBi(-16, 0, -16, 0, 1, 0)
        assertTrue(columnMayContainShipBlocks(-1, -1, bounds))
        assertFalse(columnMayContainShipBlocks(-2, -1, bounds))
        assertFalse(columnMayContainShipBlocks(-1, 0, bounds))
    }
}
