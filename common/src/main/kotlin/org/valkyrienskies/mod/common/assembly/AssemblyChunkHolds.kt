package org.valkyrienskies.mod.common.assembly

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.world.level.ChunkPos
import org.valkyrienskies.core.api.ships.properties.ChunkClaim

internal class AssemblyChunkHolds {
    enum class Destination { MISSING, LOADING, EMPTY, READY }

    private class Stop(val pos: ChunkPos, val hadShipBlocks: Boolean) {
        var count = 0
        var drawn: ((ChunkPos) -> Boolean)? = null
        fun visible() = count > 0 || drawn?.invoke(pos) == true
    }

    private class Hold(val sources: List<Stop>, val destinations: List<ChunkPos>, val started: Long) {
        val movedAgain = LongOpenHashSet()
        var ready = false
        private var releasedAt: Long? = null
        private var lastProgress = 0L
        private var remaining = 0

        fun replacing() = sources.any { it.visible() }

        fun finishedUploading(now: Long, clock: () -> Long): Boolean {
            if (!ready || sources.any { it.count != 0 }) return false
            val count = sources.count { it.visible() }
            if (count == 0) return true
            val start = releasedAt
            if (start == null) {
                lastProgress = clock()
                releasedAt = lastProgress
                remaining = count
                return false
            }
            if (count < remaining) {
                remaining = count
                lastProgress = now
            }
            return now - lastProgress >= UPLOAD_STALL_NANOS || now - start >= UPLOAD_LIMIT_NANOS
        }

        val claims = LongOpenHashSet().apply {
            for (pos in destinations) add(ChunkClaim.getClaimThenToLong(pos.x, pos.z))
            for (source in sources) remove(ChunkClaim.getClaimThenToLong(source.pos.x, source.pos.z))
        }
    }

    private val stops = Long2ObjectOpenHashMap<Stop>()
    private val held = ArrayList<Hold>()

    val size: Int get() = stops.size
    val awaitingReplacement: Boolean get() = held.isNotEmpty()
    fun isReplacement(claim: Long): Boolean = held.any { claim in it.claims && it.replacing() }
    operator fun contains(key: Long): Boolean = stops.containsKey(key)

    fun destinationChunks(): LongOpenHashSet {
        val chunks = LongOpenHashSet()
        for (hold in held) for (pos in hold.destinations) chunks.add(pos.toLong())
        return chunks
    }

    fun stop(chunks: List<ChunkPos>, hasShipBlocks: (Long) -> Boolean) {
        for (pos in chunks) {
            val key = pos.toLong()
            stops.getOrPut(key) { Stop(pos, hasShipBlocks(key)) }.count++
        }
    }

    fun restart(chunks: List<ChunkPos>, now: Long, isShipyard: (ChunkPos) -> Boolean, release: (ChunkPos) -> Unit) {
        val previous = if (held.isEmpty()) null else destinationChunks()
        val (destinations, sources) = chunks.mapNotNull { stops.get(it.toLong()) }
            .partition { isShipyard(it.pos) && !it.hadShipBlocks && previous?.contains(it.pos.toLong()) != true }
        if (previous != null && sources.any { it.pos.toLong() in previous }) {
            val moved = sources.mapTo(LongOpenHashSet()) { it.pos.toLong() }
            for (hold in held) {
                for (pos in hold.destinations) if (pos.toLong() in moved) hold.movedAgain.add(pos.toLong())
            }
        }
        releaseChunks(destinations, release)
        if (destinations.isEmpty()) {
            releaseChunks(sources, release)
        } else if (sources.isNotEmpty()) {
            held.add(Hold(sources, destinations.map { it.pos }, now))
        }
    }

    fun releaseReady(
        now: Long,
        state: (ChunkPos) -> Destination,
        release: (ChunkPos) -> Unit,
        releasedAt: () -> Long = { now },
        stillDrawn: (ChunkPos) -> Boolean = { false }
    ) {
        for (hold in held) {
            if (hold.ready) continue
            val age = now - hold.started
            val done = age >= HOLD_LIMIT_NANOS || hold.destinations.all {
                when (state(it)) {
                    Destination.READY -> true
                    Destination.EMPTY -> it.toLong() in hold.movedAgain && it.toLong() !in stops
                    Destination.MISSING -> age >= MISSING_SHIP_LIMIT_NANOS
                    Destination.LOADING -> false
                }
            }
            if (!done) continue
            releaseChunks(hold.sources, release, stillDrawn)
            hold.ready = true
        }
        held.removeIf { it.finishedUploading(now, releasedAt) }
    }

    private fun releaseChunks(
        chunks: List<Stop>, release: (ChunkPos) -> Unit, stillDrawn: ((ChunkPos) -> Boolean)? = null
    ) {
        for (stop in chunks) {
            if (--stop.count == 0) {
                stops.remove(stop.pos.toLong())
                stop.drawn = stillDrawn
                release(stop.pos)
            }
        }
    }

    fun clear() {
        stops.clear()
        held.clear()
    }

    private companion object {
        const val UPLOAD_STALL_NANOS = 100_000_000L
        const val UPLOAD_LIMIT_NANOS = 1_000_000_000L
        const val MISSING_SHIP_LIMIT_NANOS = 1_000_000_000L
        const val HOLD_LIMIT_NANOS = 3_000_000_000L
    }
}
