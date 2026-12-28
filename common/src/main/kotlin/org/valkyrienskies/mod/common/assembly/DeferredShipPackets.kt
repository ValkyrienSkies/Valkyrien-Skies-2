package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongSet
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket

internal class DeferredShipPackets {
    sealed class Update(val chunk: Long) {
        class Vanilla(chunk: Long, val packet: Packet<*>) : Update(chunk)
        class Custom(chunk: Long, val action: Runnable) : Update(chunk)
    }

    private val queue = ArrayDeque<Update>()
    private val priority = ArrayDeque<Update>()
    private val latest = Long2ObjectOpenHashMap<Update>()

    @get:Synchronized
    val size get() = queue.size + priority.size

    @Synchronized
    fun add(update: Update) {
        queue.addLast(update)
        latest.put(update.chunk, update)
    }

    @Synchronized
    fun hasPending(chunk: Long) = latest.containsKey(chunk)

    @Synchronized
    fun prioritize(chunks: LongSet) {
        repeat(queue.size) {
            val update = queue.removeFirst()
            if (update.chunk in chunks) priority.addLast(update) else queue.addLast(update)
        }
    }

    @Synchronized
    fun poll(allowChunk: Boolean): Update? {
        val next = if (priority.isEmpty()) queue else priority
        val update = next.firstOrNull() ?: return null
        if (!allowChunk && update is Update.Vanilla && update.packet is ClientboundLevelChunkWithLightPacket) return null
        next.removeFirst()
        if (latest.get(update.chunk) === update) latest.remove(update.chunk)
        return update
    }

    @Synchronized
    fun clear() {
        queue.clear()
        priority.clear()
        latest.clear()
    }
}
