package org.valkyrienskies.mod.common.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ShipCollisionColumnsTest {
    @Test
    fun `stacked panes and overlapping wall posts have no internal landings`() {
        val columns = ShipCollisionColumns()
        repeat(4) { index ->
            val y = index.toDouble()
            columns.consume(0.4375, y, 0.0, 0.5625, y + 1.0, 1.0)
            columns.consume(1.25, y, 0.25, 1.75, y + 1.5, 0.75)
        }
        assertEquals(2, columns.boxes.size)
        assertEquals(4.0, columns.boxes[0].maxY)
        assertEquals(4.5, columns.boxes[1].maxY)
    }

    @Test
    fun `slab gaps and stair treads stay open`() {
        val columns = ShipCollisionColumns()
        columns.consume(0.0, 0.0, 0.0, 1.0, 0.5, 1.0)
        columns.consume(0.0, 1.0, 0.0, 1.0, 1.5, 1.0)
        columns.consume(0.0, 1.5, 0.0, 0.5, 2.0, 1.0)
        assertEquals(3, columns.boxes.size)
        assertEquals(0.5, columns.boxes[0].maxY)
        assertEquals(1.5, columns.boxes[1].maxY)
    }
}
