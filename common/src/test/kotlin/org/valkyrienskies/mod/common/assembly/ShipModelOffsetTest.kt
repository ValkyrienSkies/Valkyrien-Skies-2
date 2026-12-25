package org.valkyrienskies.mod.common.assembly

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.minecraft.core.BlockPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.internal.ships.VsiServerShip

class ShipModelOffsetTest {
    @Test
    fun `first chunk send can see the offset before the ship loads`() {
        val ship = mockk<VsiServerShip>()
        val offset = ShipModelOffset(64, 0, -32)
        every { ship.getAttachmentBeforeLoad(ShipModelOffset::class.java) } returns offset
        assertEquals(offset, ShipModelOffset.of(ship))
    }

    @Test
    fun `moving shipyard sections keeps the original model coordinates`() {
        val ship = mockk<VsiServerShip>()
        every { ship.getAttachmentBeforeLoad(ShipModelOffset::class.java) } returns ShipModelOffset(64, 7, -32)
        every { ship.setAttachmentBeforeLoad(any<ShipModelOffset>()) } returns null
        ShipModelOffset.shiftHeight(ship, -64)
        verify { ship.setAttachmentBeforeLoad(ShipModelOffset(64, 71, -32)) }
    }

    @Test
    fun `splitting a ship preserves the original block coordinates`() {
        val world = BlockPos(29000000, 93, -27000000)
        val parent = BlockPos(-28669957, 128, 12290042)
        val child = BlockPos(-28665858, 128, 12290042)
        val offset = ShipModelOffset.forMove(null, world, parent)
        val ship = mockk<LoadedServerShip>()
        every { ship.getAttachment(ShipModelOffset::class.java) } returns offset
        val next = ShipModelOffset.forMove(ship, parent.offset(8, 1, 3), child)
        assertEquals(world.offset(8, 1, 3), child.offset(next.x, next.y, next.z))
    }
}
