package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.world.level.ChunkPos

internal class AssemblyChunkHolds {
    enum class Destination { MISSING, LOADING, READY }

    private class Hold(val sources: List<ChunkPos>, val destinations: List<ChunkPos>, val started: Long)

    private val stops = Long2IntOpenHashMap()
    private val existingShipChunks = LongOpenHashSet()
    private val held = ArrayList<Hold>()

    val size: Int get() = stops.size
    operator fun contains(key: Long): Boolean = stops.containsKey(key)

    fun stop(chunks: List<ChunkPos>, hasShipBlocks: (Long) -> Boolean) {
        for (pos in chunks) {
            val key = pos.toLong()
            if (stops.addTo(key, 1) == 0 && hasShipBlocks(key)) existingShipChunks.add(key)
        }
    }

    fun restart(chunks: List<ChunkPos>, now: Long, isShipyard: (ChunkPos) -> Boolean, release: (ChunkPos) -> Unit) {
        val (destinations, sources) = chunks.partition { isShipyard(it) && it.toLong() !in existingShipChunks }
        releaseChunks(destinations, release)
        if (destinations.isEmpty()) {
            releaseChunks(sources, release)
        } else if (sources.isNotEmpty()) {
            held.add(Hold(sources, destinations, now))
        }
    }

    fun releaseReady(now: Long, state: (ChunkPos) -> Destination, release: (ChunkPos) -> Unit) {
        held.removeIf { hold ->
            val age = now - hold.started
            val done = age >= HOLD_LIMIT_NANOS || hold.destinations.all {
                when (state(it)) {
                    Destination.READY -> true
                    Destination.MISSING -> age >= MISSING_SHIP_LIMIT_NANOS
                    Destination.LOADING -> false
                }
            }
            if (done) releaseChunks(hold.sources, release)
            done
        }
    }

    private fun releaseChunks(chunks: List<ChunkPos>, release: (ChunkPos) -> Unit) {
        for (pos in chunks) {
            val key = pos.toLong()
            val count = stops.get(key)
            if (count > 1) {
                stops.put(key, count - 1)
            } else if (count == 1) {
                stops.remove(key)
                existingShipChunks.remove(key)
                release(pos)
            }
        }
    }

    fun clear() {
        stops.clear()
        existingShipChunks.clear()
        held.clear()
    }

    private companion object {
        const val MISSING_SHIP_LIMIT_NANOS = 1_000_000_000L
        const val HOLD_LIMIT_NANOS = 3_000_000_000L
    }
}
