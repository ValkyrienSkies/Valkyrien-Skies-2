package org.valkyrienskies.mod.common.assembly

import io.mockk.mockk
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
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
    fun `new assemblies pass a fleet backlog without overtaking their own snapshots`() {
        val fleet = List(500) { mockk<ClientboundLevelChunkWithLightPacket>() }
        val first = mockk<ClientboundLevelChunkWithLightPacket>()
        val edit = mockk<ClientboundBlockUpdatePacket>()
        val second = mockk<ClientboundLevelChunkWithLightPacket>()
        val later = mockk<ClientboundSectionBlocksUpdatePacket>()
        fleet.forEachIndexed { i, chunk -> packets.add(Update(i.toLong(), chunk)) }
        packets.add(Update(500, first))
        packets.add(Update(500, edit))
        packets.add(Update(501, second))
        packets.prioritize(LongOpenHashSet.of(500, 501))
        assertEquals(503, packets.size)
        assertSame(first, packets.poll(true))
        packets.add(Update(500, later))
        packets.prioritize(LongOpenHashSet.of(500, 501))
        assertSame(edit, packets.poll(false))
        assertTrue(packets.hasPending(500))
        assertNull(packets.poll(false))
        assertSame(second, packets.poll(true))
        assertSame(later, packets.poll(false))
        assertFalse(packets.hasPending(500))
        fleet.forEach { assertSame(it, packets.poll(true)) }
        assertEquals(0, packets.size)
    }

    @Test
    fun `changing levels discards both snapshots and pending positions`() {
        packets.add(Update(9, mockk<ClientboundLevelChunkWithLightPacket>()))
        packets.prioritize(LongOpenHashSet.of(9))
        packets.clear()
        assertNull(packets.poll(true))
        assertFalse(packets.hasPending(9))
    }
}
