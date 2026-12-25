package org.valkyrienskies.mod.common.assembly

import io.mockk.mockk
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.common.assembly.DeferredShipPackets.Update

class DeferredShipPacketsTest {
    private val packets = DeferredShipPackets()

    @Test
    fun `block changes stay behind their snapshot while another chunk waits for the next frame`() {
        val first = mockk<ClientboundLevelChunkWithLightPacket>()
        val second = mockk<ClientboundLevelChunkWithLightPacket>()
        val edit = mockk<ClientboundBlockUpdatePacket>()
        val section = mockk<ClientboundSectionBlocksUpdatePacket>()
        packets.add(Update(4, first))
        packets.add(Update(7, second))
        packets.add(Update(4, edit))
        assertFalse(packets.hasPending(8))
        assertSame(first, packets.poll(true))
        assertNull(packets.poll(false))
        assertTrue(packets.hasPending(4))
        packets.add(Update(4, section))
        assertSame(second, packets.poll(true))
        assertFalse(packets.hasPending(7))
        assertSame(edit, packets.poll(false))
        assertTrue(packets.hasPending(4))
        assertSame(section, packets.poll(false))
        assertFalse(packets.hasPending(4))
        assertEquals(0, packets.size)
    }

    @Test
    fun `changing levels discards both snapshots and pending positions`() {
        packets.add(Update(9, mockk<ClientboundLevelChunkWithLightPacket>()))
        packets.clear()
        assertNull(packets.poll(true))
        assertFalse(packets.hasPending(9))
    }
}
