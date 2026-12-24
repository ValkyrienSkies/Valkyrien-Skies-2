package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket

internal class DeferredShipPackets {
    class Update(val chunk: Long, val packet: Packet<*>)

    private val queue = ArrayDeque<Update>()
    private val latest = Long2ObjectOpenHashMap<Update>()

    @get:Synchronized
    val size get() = queue.size

    @Synchronized
    fun add(update: Update) {
        queue.addLast(update)
        latest.put(update.chunk, update)
    }

    @Synchronized
    fun hasPending(chunk: Long) = latest.containsKey(chunk)

    @Synchronized
    fun poll(allowChunk: Boolean): Packet<*>? {
        val update = queue.firstOrNull() ?: return null
        if (!allowChunk && update.packet is ClientboundLevelChunkWithLightPacket) return null
        queue.removeFirst()
        if (latest.get(update.chunk) === update) latest.remove(update.chunk)
        return update.packet
    }

    @Synchronized
    fun clear() {
        queue.clear()
        latest.clear()
    }
}
