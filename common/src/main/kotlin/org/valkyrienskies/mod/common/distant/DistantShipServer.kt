package org.valkyrienskies.mod.common.distant

import it.unimi.dsi.fastutil.doubles.DoubleArrayList
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.Util
import net.minecraft.core.BlockPos
import net.minecraft.core.Registry
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ChunkMap
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.chunk.LevelChunk
import org.apache.logging.log4j.LogManager
import org.joml.Vector3d
import org.joml.primitives.AABBd
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipTransform
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.core.util.signedDistanceTo
import org.valkyrienskies.mod.common.VS2ChunkAllocator
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.networking.DistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketDistantShip
import org.valkyrienskies.mod.common.networking.PacketDistantShipSections
import org.valkyrienskies.mod.common.networking.PacketDistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips
import org.valkyrienskies.mod.common.networking.VsMessages
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.compat.LoadedMods
import org.valkyrienskies.mod.compat.lod.DhServerConfig
import org.valkyrienskies.mod.mixin.accessors.server.level.ChunkMapAccessor
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object DistantShipServer {
    private val logger = LogManager.getLogger("Valkyrien Skies Distant Ships")

    /** Without Distant Horizons, the server limit is never below 32 chunks. */
    private const val MIN_DEFAULT_MAX_RENDER_DISTANCE = 32 * 16
    private const val PRELOAD_HYSTERESIS = 16.0
    private const val SNAPSHOT_IDLE_TICKS = 20L * 60
    private const val MAX_CONCURRENT_READS = 8
    private const val MAX_PENDING_INSPECTIONS_PER_TICK = 16
    private const val INITIAL_RETRY_DELAY_TICKS = 20L
    private const val MAX_RETRY_DELAY_TICKS = 20L * 30
    private const val TRANSFORM_EPSILON = 1.0e-4

    /** One encoded section of a snapshot, and the revision it last changed at. */
    private class SectionEntry(val bytes: ByteArray, val hasBlocks: Boolean, val revision: Int)

    private class Snapshot(val dimension: String, var revision: Int, var shipAABB: IntArray, var lastUsedTick: Long) {
        val baseRevision = revision
        val sections = Long2ObjectOpenHashMap<SectionEntry>()
        val removedAt = Long2IntOpenHashMap()
        private var blockSections = 0

        val hasBlocks get() = blockSections > 0

        fun put(key: Long, entry: SectionEntry) {
            sections.put(key, entry)?.let(::forget)
            if (entry.hasBlocks) blockSections++
            removedAt.remove(key)
        }

        fun remove(key: Long, revision: Int) {
            forget(sections.remove(key) ?: return)
            removedAt.put(key, revision)
        }

        private fun forget(entry: SectionEntry) {
            if (entry.hasBlocks) blockSections--
        }

        fun assemble(keys: LongArray): ByteArray {
            val entries = ArrayList<ByteArray>(keys.size)
            for (key in keys) sections.get(key)?.let { entries.add(it.bytes) }
            return DistantShipSnapshots.assemble(entries)
        }

        fun parts(): ArrayDeque<LongArray> {
            val keys = sections.keys.toLongArray().also { it.sort() } // SectionPos keys sort by column, then Y
            val parts = ArrayDeque<LongArray>()
            val part = LongArrayList()
            var partBytes = 0
            for (key in keys) {
                val size = sections.get(key).bytes.size
                if (!part.isEmpty && partBytes + size > DistantShipSnapshots.PART_BYTES) {
                    parts.addLast(part.toLongArray())
                    part.clear()
                    partBytes = 0
                }
                part.add(key)
                partBytes += size
            }
            if (!part.isEmpty) parts.addLast(part.toLongArray())
            return parts
        }

        fun changedSince(revision: Int): ByteArray {
            val entries = ArrayList<ByteArray>()
            for (entry in sections.values) {
                if (entry.revision > revision) entries.add(entry.bytes)
            }
            return DistantShipSnapshots.assemble(entries)
        }

        fun removedSince(revision: Int): LongArray {
            val removed = LongArrayList()
            for (entry in removedAt.long2IntEntrySet()) {
                if (entry.intValue > revision) removed.add(entry.longKey)
            }
            return removed.toLongArray()
        }
    }

    private class SentShip(var revision: Int) {
        val transform = DoubleArray(DistantShipTransforms.SIZE)
        var stream: SnapshotStream? = null
    }

    private class SnapshotStream(val source: Snapshot, val parts: ArrayDeque<LongArray>)

    private class Outgoing(val packet: Any, val bytes: Long, val commit: () -> Unit)

    private class ParsedSection(val key: Long, val bytes: ByteArray, val hasBlocks: Boolean)

    private class PendingRead(
        val readAll: CompletableFuture<Void>,
        val children: List<CompletableFuture<*>>,
        val dirtyChunks: LongOpenHashSet = LongOpenHashSet()
    ) {
        fun cancel() {
            children.forEach { it.cancel(false) }
            readAll.cancel(false)
        }
    }

    private class RemoteClientState {
        var clientViewDistance = 0
        var renderDistantShips = false
        var clientDimension: String? = null
        var sentDimension: String? = null
        var byteCredits = Long.MIN_VALUE
        val sent = Long2ObjectOpenHashMap<SentShip>()
        val pending = LongLinkedOpenHashSet()
        val unavailable = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE) }

        fun clear() {
            sent.clear()
            pending.clear()
            unavailable.clear()
            byteCredits = Long.MIN_VALUE
        }
    }

    private val players = HashMap<UUID, RemoteClientState>()
    private val snapshots = Long2ObjectOpenHashMap<Snapshot>()
    private val revisions = Long2IntOpenHashMap()
    private val changedShips = Long2LongOpenHashMap()
    private val dirtySections = Long2ObjectOpenHashMap<LongOpenHashSet>()
    private val reading = Long2ObjectOpenHashMap<PendingRead>()
    private val readFailures = Long2IntOpenHashMap()
    private val retryAfterTick = Long2LongOpenHashMap()
    /** The server's tick count; 0 before the first tick. */
    private val tick: Long get() = server?.tickCount?.toLong() ?: 0L
    private var server: MinecraftServer? = null
    internal var packetSender: (ServerPlayer, Any) -> Unit = ::sendMessage
    internal var backgroundExecutor: Executor = Util.backgroundExecutor()

    private fun clearCachedState() {
        snapshots.clear()
        revisions.clear()
        changedShips.clear()
        dirtySections.clear()
        reading.values.forEach { it.cancel() }
        reading.clear()
        readFailures.clear()
        retryAfterTick.clear()
    }

    private fun resetState() {
        players.clear()
        clearCachedState()
    }

    @JvmStatic
    fun clear() {
        resetState()
        server = null
    }

    internal fun resetForTest() {
        clear()
        packetSender = ::sendMessage
        backgroundExecutor = Util.backgroundExecutor()
    }

    fun setRenderDistance(player: ServerPlayer, viewDistance: Int, renderDistantShips: Boolean, dimension: String) {
        if (viewDistance <= 0) {
            player.connection.disconnect(Component.literal("Invalid ship render distance: $viewDistance"))
            return
        }
        val state = players.getOrPut(player.uuid) { RemoteClientState() }
        if (!renderDistantShips || (state.clientDimension != null && state.clientDimension != dimension)) {
            state.clear()
        }
        state.clientViewDistance = viewDistance
        state.renderDistantShips = renderDistantShips
        state.clientDimension = dimension
    }

    @JvmStatic
    fun onBlockChanged(level: Level, pos: BlockPos) {
        if (level !is ServerLevel || !VSGameConfig.SERVER.DistantShips.enabled || players.isEmpty()) return
        val chunkX = pos.x shr 4
        val chunkZ = pos.z shr 4
        if (!VS2ChunkAllocator.isChunkInShipyardCompanion(chunkX, chunkZ)) return
        val ship = level.shipObjectWorld.allShips.getByChunkPos(chunkX, chunkZ, level.dimensionId) ?: return
        val id = ship.id
        if (snapshots.containsKey(id) || reading.containsKey(id)) {
            dirtySections.getOrPut(id) { LongOpenHashSet() }.add(SectionPos.asLong(pos))
        }
        reading.get(id)?.dirtyChunks?.add(ChunkPos.asLong(chunkX, chunkZ))
        if (!changedShips.containsKey(id)) changedShips.put(id, tick)
    }

    private fun removeShipFromServerAndPlayers(server: MinecraftServer, shipId: Long) {
        snapshots.remove(shipId)
        changedShips.remove(shipId)
        dirtySections.remove(shipId)
        reading.remove(shipId)?.cancel()
        readFailures.remove(shipId)
        retryAfterTick.remove(shipId)
        for ((uuid, state) in players) {
            state.pending.remove(shipId)
            state.unavailable.remove(shipId)
            if (state.sent.remove(shipId) != null) {
                server.playerList.getPlayer(uuid)?.let { packetSender(it, PacketRemoveDistantShips(longArrayOf(shipId))) }
            }
        }
    }

    @JvmStatic
    fun onShipDimensionChanged(shipId: Long) {
        val server = server ?: return
        if (!server.isSameThread) {
            server.execute { onShipDimensionChanged(shipId) }
            return
        }
        removeShipFromServerAndPlayers(server, shipId)
        revisions.addTo(shipId, 1)
    }

    @JvmStatic
    fun onShipDeleted(shipId: Long) {
        val server = server ?: return
        if (!server.isSameThread) {
            server.execute { onShipDeleted(shipId) }
            return
        }
        revisions.remove(shipId)
        removeShipFromServerAndPlayers(server, shipId)
    }

    @JvmStatic
    fun tick(server: MinecraftServer) {
        if (this.server != null && this.server !== server) {
            resetState()
        }
        this.server = server
        if (players.isEmpty()) {
            clearCachedState()
            return
        }
        players.keys.removeIf { server.playerList.getPlayer(it) == null }
        if (players.isEmpty()) {
            clearCachedState()
            return
        }

        if (!VSGameConfig.SERVER.DistantShips.enabled) {
            for ((uuid, state) in players) {
                if (state.sent.isNotEmpty()) {
                    server.playerList.getPlayer(uuid)?.let { packetSender(it, PacketRemoveDistantShips(state.sent.keys.toLongArray())) }
                }
                state.clear()
            }
            clearCachedState()
            return
        }

        applyBlockChanges(VSGameConfig.SERVER.DistantShips.blockUpdateDelayTicks)
        for (player in server.playerList.players) {
            val state = players[player.uuid] ?: continue
            tickPlayer(player, state)
        }
        if (tick % 200 == 0L) evictSnapshots()
    }

    private fun tickPlayer(player: ServerPlayer, state: RemoteClientState) {
        val level = player.serverLevel()
        val dimension = level.dimensionId
        if (state.sentDimension != dimension) {
            state.clear()
            state.sentDimension = dimension
        }
        if (state.clientDimension != dimension || !state.renderDistantShips) {
            return
        }

        val maxBytesPerTick = effectiveMaxBytesPerTick()
        state.byteCredits = if (state.byteCredits == Long.MIN_VALUE) {
            maxBytesPerTick
        } else {
            min(maxBytesPerTick, state.byteCredits + maxBytesPerTick)
        }

        val phase = player.id.toLong()
        if ((tick + phase) % VSGameConfig.SERVER.DistantShips.reevaluateIntervalTicks == 0L) {
            reevaluate(player, level, state, min(state.clientViewDistance, effectiveMaxRenderDistance(level.server)))
        }
        sendPending(player, level, state)
        if ((tick + phase) % VSGameConfig.SERVER.DistantShips.transformUpdateIntervalTicks == 0L) sendTransforms(player, level, state)
    }

    private fun effectiveMaxBytesPerTick(): Long =
        VSGameConfig.SERVER.DistantShips.maxKilobytesPerPlayerPerTick.toLong() * 1024L

    private fun effectiveMaxRenderDistance(server: MinecraftServer): Int {
        val configured = VSGameConfig.SERVER.DistantShips.maxRenderDistanceBlocks
        if (configured > 0) return configured
        if (LoadedMods.distantHorizons) {
            val lodDistance = DhServerConfig.maxLodDistanceBlocks()
            if (lodDistance > 0) return lodDistance
        }
        return max(MIN_DEFAULT_MAX_RENDER_DISTANCE, server.playerList.viewDistance * 16)
    }

    private inline fun forEachShipInShell(
        level: ServerLevel,
        x: Double,
        y: Double,
        z: Double,
        innerRadius: Double,
        outerRadius: Double,
        action: (ServerShip) -> Unit
    ) {
        val dimension = level.dimensionId
        val ships = level.shipObjectWorld.allShips
        val r = outerRadius
        val h = min(innerRadius / sqrt(3.0), r)
        val scratch = AABBd()
        if (h <= 0.0) {
            scratch.setMin(x - r, y - r, z - r).setMax(x + r, y + r, z + r)
            for (ship in ships.getIntersecting(scratch, dimension)) {
                action(ship)
            }
            return
        }
        scratch.setMin(x - r, y + h, z - r).setMax(x + r, y + r, z + r)
        for (ship in ships.getIntersecting(scratch, dimension)) action(ship)
        scratch.setMin(x - r, y - r, z - r).setMax(x + r, y - h, z + r)
        for (ship in ships.getIntersecting(scratch, dimension)) action(ship)
        scratch.setMin(x + h, y - h, z - r).setMax(x + r, y + h, z + r)
        for (ship in ships.getIntersecting(scratch, dimension)) action(ship)
        scratch.setMin(x - r, y - h, z - r).setMax(x - h, y + h, z + r)
        for (ship in ships.getIntersecting(scratch, dimension)) action(ship)
        scratch.setMin(x - h, y - h, z + h).setMax(x + h, y + h, z + r)
        for (ship in ships.getIntersecting(scratch, dimension)) action(ship)
        scratch.setMin(x - h, y - h, z - r).setMax(x + h, y + h, z - h)
        for (ship in ships.getIntersecting(scratch, dimension)) action(ship)
    }

    /** Find the ships this player should have as distant ships. */
    private fun reevaluate(player: ServerPlayer, level: ServerLevel, state: RemoteClientState, distance: Int) {
        if (distance <= VSCoreConfig.SERVER.shipLoadDistance) {
            if (state.sent.isNotEmpty()) {
                packetSender(player, PacketRemoveDistantShips(state.sent.keys.toLongArray()))
                state.sent.clear()
            }
            state.pending.clear()
            state.unavailable.clear()
            return
        }
        val known = (player as PlayerKnownShipsDuck).vs_getKnownShips()
        val preload = max(16.0, VSCoreConfig.SERVER.shipLoadDistance * VSGameConfig.SERVER.DistantShips.preloadDistanceFraction)
        val x = player.x
        val y = player.y
        val z = player.z
        val position = Vector3d(x, y, z)
        val removalDistance = distance + VSGameConfig.SERVER.DistantShips.removalMarginBlocks

        val wanted = LongOpenHashSet()
        val retainedUnavailable = LongOpenHashSet()
        val added = ArrayList<Pair<Double, Long>>()
        val visited = LongOpenHashSet()
        forEachShipInShell(level, x, y, z, max(0.0, preload - PRELOAD_HYSTERESIS), removalDistance.toDouble()) { ship ->
            if (ship.shipAABB == null || !visited.add(ship.id)) return@forEachShipInShell
            val id = ship.id
            val shipDistance = ship.worldAABB.signedDistanceTo(position)
            val isSent = state.sent.containsKey(id)
            val inRange = shipDistance <= if (isSent) removalDistance else distance
            val needed = !known.contains(id) || shipDistance >= if (isSent) preload - PRELOAD_HYSTERESIS else preload
            if (inRange && needed) {
                val currentRev = revisions.get(id)
                if (state.unavailable.get(id) == currentRev) {
                    retainedUnavailable.add(id)
                    return@forEachShipInShell
                }
                wanted.add(id)
                if (!isSent && !state.pending.contains(id)) added.add(shipDistance to id)
            }
        }

        val unavailableIterator = state.unavailable.keys.iterator()
        while (unavailableIterator.hasNext()) {
            if (!retainedUnavailable.contains(unavailableIterator.nextLong())) unavailableIterator.remove()
        }

        val removed = LongArrayList()
        val sentIterator = state.sent.keys.iterator()
        while (sentIterator.hasNext()) {
            val id = sentIterator.nextLong()
            if (!wanted.contains(id)) {
                removed.add(id)
                sentIterator.remove()
            }
        }
        if (!removed.isEmpty) packetSender(player, PacketRemoveDistantShips(removed.toLongArray()))

        val pendingIterator = state.pending.iterator()
        while (pendingIterator.hasNext()) {
            if (!wanted.contains(pendingIterator.nextLong())) pendingIterator.remove()
        }
        added.sortBy { it.first }
        for ((_, id) in added) state.pending.add(id)
    }

    private fun sendPending(
        player: ServerPlayer, level: ServerLevel, state: RemoteClientState
    ) {
        if (state.pending.isEmpty() || state.byteCredits <= 0L) return
        var shipBudget = VSGameConfig.SERVER.DistantShips.snapshotsPerPlayerPerTick
        var sentAny = false
        var inspected = 0
        val maxInspections = max(MAX_PENDING_INSPECTIONS_PER_TICK, shipBudget * 4)
        val removed = LongArrayList()
        val deferred = LongArrayList()
        val iterator = state.pending.iterator()
        while (shipBudget > 0 && state.byteCredits > 0L && inspected < maxInspections && iterator.hasNext()) {
            inspected++
            val id = iterator.nextLong()
            val ship = level.shipObjectWorld.allShips.getById(id)
            if (ship == null || ship.shipAABB == null || ship.chunkClaimDimension != level.dimensionId) {
                iterator.remove()
                if (state.sent.remove(id) != null) removed.add(id)
                continue
            }
            val snapshot = snapshotFor(level, ship)
            if (snapshot == null) {
                iterator.remove()
                deferred.add(id)
                continue
            }
            if (!snapshot.hasBlocks) {
                iterator.remove()
                state.unavailable.put(id, snapshot.revision)
                if (state.sent.remove(id) != null) removed.add(id)
                continue
            }
            var upToDate = false
            var sentShip = false
            while (state.byteCredits > 0L) {
                val message = nextMessage(level, state, ship, snapshot)
                if (message == null) {
                    upToDate = true
                    break
                }
                if (sentAny && message.bytes > state.byteCredits) break
                message.commit()
                packetSender(player, message.packet)
                state.byteCredits -= message.bytes
                sentAny = true
                sentShip = true
            }
            if (sentShip) shipBudget--
            if (!upToDate) break // Out of budget: this ship stays first in line.
            iterator.remove()
            state.unavailable.remove(id)
        }
        for (i in 0 until deferred.size) {
            state.pending.add(deferred.getLong(i))
        }
        if (!removed.isEmpty) {
            packetSender(player, PacketRemoveDistantShips(removed.toLongArray()))
        }
    }

    private fun nextMessage(
        level: ServerLevel, state: RemoteClientState, ship: ServerShip, snapshot: Snapshot
    ): Outgoing? {
        val id = ship.id
        val dimension = level.dimensionId
        val sentShip = state.sent.get(id)
        val stream = sentShip?.stream
        if (stream != null && stream.source === snapshot) {
            val part = snapshot.assemble(stream.parts.first())
            return Outgoing(
                PacketDistantShipSections(
                    id, dimension, sentShip.revision, sentShip.revision, snapshot.shipAABB, part, LongArray(0)
                ),
                part.size.toLong()
            ) {
                stream.parts.removeFirst()
                if (stream.parts.isEmpty()) sentShip.stream = null
            }
        }
        if (sentShip != null && stream == null) {
            if (sentShip.revision == snapshot.revision) return null
            if (sentShip.revision >= snapshot.baseRevision) {
                val sections = snapshot.changedSince(sentShip.revision)
                if (sections.size <= DistantShipSnapshots.MAX_PAYLOAD_BYTES) {
                    val removedSections = snapshot.removedSince(sentShip.revision)
                    return Outgoing(
                        PacketDistantShipSections(
                            id, dimension, sentShip.revision, snapshot.revision, snapshot.shipAABB, sections,
                            removedSections
                        ),
                        sections.size + removedSections.size * 8L
                    ) { sentShip.revision = snapshot.revision }
                }
            }
        }
        val parts = snapshot.parts()
        val first = snapshot.assemble(parts.removeFirst())
        val transform = DoubleArray(DistantShipTransforms.SIZE)
        writeTransform(ship.transform, transform)
        return Outgoing(
            PacketDistantShip(
                id, dimension, snapshot.revision, snapshot.shipAABB, transform,
                VSGameConfig.SERVER.DistantShips.transformUpdateIntervalTicks, first, parts.size
            ),
            first.size.toLong()
        ) {
            val newSent = SentShip(snapshot.revision)
            System.arraycopy(transform, 0, newSent.transform, 0, transform.size)
            if (parts.isNotEmpty()) newSent.stream = SnapshotStream(snapshot, parts)
            state.sent.put(id, newSent)
        }
    }

    private fun sendTransforms(player: ServerPlayer, level: ServerLevel, state: RemoteClientState) {
        if (state.sent.isEmpty()) return
        val dimension = level.dimensionId
        val ids = LongArrayList()
        val values = DoubleArrayList()
        val scratch = DoubleArray(DistantShipTransforms.SIZE)
        for (entry in state.sent.long2ObjectEntrySet()) {
            val ship = level.shipObjectWorld.allShips.getById(entry.longKey) ?: continue
            if (ship.chunkClaimDimension != dimension) continue
            writeTransform(ship.transform, scratch)
            val last = entry.value.transform
            var changed = false
            for (i in scratch.indices) {
                if (Math.abs(scratch[i] - last[i]) > TRANSFORM_EPSILON) {
                    changed = true
                    break
                }
            }
            if (!changed) continue
            System.arraycopy(scratch, 0, last, 0, scratch.size)
            ids.add(entry.longKey)
            values.addElements(values.size, scratch)
        }
        if (!ids.isEmpty) {
            packetSender(
                player,
                PacketDistantShipTransforms(
                    dimension, VSGameConfig.SERVER.DistantShips.transformUpdateIntervalTicks, ids.toLongArray(), values.toDoubleArray()
                )
            )
        }
    }

    /** Queue changed ships for every player that has them, once their changes have settled. */
    private fun applyBlockChanges(delayTicks: Int) {
        if (changedShips.isEmpty()) return
        val iterator = changedShips.long2LongEntrySet().iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (tick - entry.longValue < delayTicks) continue
            val id = entry.longKey
            iterator.remove()
            revisions.addTo(id, 1)
            readFailures.remove(id)
            retryAfterTick.remove(id)
            for (state in players.values) {
                state.unavailable.remove(id)
                if (state.sent.containsKey(id)) state.pending.addAndMoveToFirst(id)
            }
        }
    }

    /**
     * The current snapshot of [ship], or null while its saved chunks are read from disk. Loaded chunks are read
     * directly; the rest are read from the region files without loading them.
     */
    private fun snapshotFor(level: ServerLevel, ship: ServerShip): Snapshot? {
        val dimension = level.dimensionId
        if (ship.chunkClaimDimension != dimension) return null
        val id = ship.id
        val revision = revisions.get(id)
        val cached = snapshots.get(id)?.let {
            if (it.dimension == dimension) it else {
                snapshots.remove(id)
                dirtySections.remove(id)
                null
            }
        }
        if (cached != null && cached.revision == revision) {
            cached.lastUsedTick = tick
            return cached
        }
        if (reading.containsKey(id) || (retryAfterTick.containsKey(id) && tick < retryAfterTick.get(id))) {
            return null
        }
        val sectionsY = sectionRange(level, ship)
        if (cached != null) {
            if (updateSnapshot(level, ship, cached, revision, sectionsY)) return cached
            snapshots.remove(id) // A dirty section's chunk was unloaded: build the whole ship again.
        }

        val chunks = LongArrayList()
        ship.activeChunksSet.forEach { chunkX, chunkZ -> chunks.add(ChunkPos.asLong(chunkX, chunkZ)) }
        val missing = LongArrayList()
        for (i in 0 until chunks.size) {
            val key = chunks.getLong(i)
            if (level.chunkSource.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) == null) missing.add(key)
        }
        if (missing.isEmpty) {
            dirtySections.remove(id) // This build has every change so far.
            val snapshot = Snapshot(dimension, revision, aabbOf(ship), tick)
            for (i in 0 until chunks.size) {
                val key = chunks.getLong(i)
                val chunk = level.chunkSource.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) ?: continue
                writeLoadedSections(level, chunk, sectionsY, revision, snapshot)
            }
            return store(id, snapshot)
        }

        if (reading.size >= MAX_CONCURRENT_READS) return null
        val biomes = level.registryAccess().registryOrThrow(Registries.BIOME)
        val parsed = Long2ObjectOpenHashMap<CompletableFuture<List<ParsedSection>>>()
        try {
            val chunkMap = level.chunkSource.chunkMap
            for (i in 0 until missing.size) {
                val key = missing.getLong(i)
                parsed.put(key, readSavedChunk(chunkMap, ChunkPos(key)).thenApplyAsync({ tag ->
                    tag.map { parseSavedChunk(id, it, ChunkPos.getX(key), ChunkPos.getZ(key), sectionsY, biomes) }
                        .orElse(emptyList())
                }, backgroundExecutor))
            }
        } catch (e: Exception) {
            parsed.values.forEach { it.cancel(false) }
            logger.warn("Could not start reading the chunks of ship {} for distant rendering", id, e)
            scheduleReadRetry(id)
            return null
        }
        val readAll = CompletableFuture.allOf(*parsed.values.toTypedArray())
        val pendingRead = PendingRead(readAll, parsed.values.toList())
        reading.put(id, pendingRead)
        readAll.whenComplete { _, error ->
            level.server.execute {
                if (reading.get(id) !== pendingRead) return@execute // cleared or deleted meanwhile
                reading.remove(id)
                if (error != null) {
                    logger.warn("Could not read the chunks of ship {} for distant rendering", id, error)
                    scheduleReadRetry(id)
                    return@execute
                }
                val latest = level.shipObjectWorld.allShips.getById(id) ?: return@execute
                if (latest.chunkClaimDimension != dimension) return@execute
                val latestSectionsY = sectionRange(level, latest)
                val builtRevision = revisions.get(id)
                val latestChunks = LongArrayList()
                latest.activeChunksSet.forEach { chunkX, chunkZ -> latestChunks.add(ChunkPos.asLong(chunkX, chunkZ)) }
                val snapshot = Snapshot(dimension, builtRevision, aabbOf(latest), tick)
                for (i in 0 until latestChunks.size) {
                    val key = latestChunks.getLong(i)
                    val chunk = level.chunkSource.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key))
                    if (chunk != null) {
                        writeLoadedSections(level, chunk, latestSectionsY, builtRevision, snapshot)
                        continue
                    }
                    // Abort without clearing dirtySections if a chunk unloaded, changed on disk, or Y range grew mid-read.
                    val future = parsed.get(key)
                    if (future == null || pendingRead.dirtyChunks.contains(key)
                        || latestSectionsY.first < sectionsY.first || latestSectionsY.last > sectionsY.last
                    ) {
                        return@execute
                    }
                    for (section in future.getNow(emptyList())) {
                        snapshot.put(section.key, SectionEntry(section.bytes, section.hasBlocks, builtRevision))
                    }
                }
                dirtySections.remove(id)
                store(id, snapshot)
            }
        }
        return null
    }

    private fun updateSnapshot(
        level: ServerLevel, ship: ServerShip, snapshot: Snapshot, revision: Int, sectionsY: IntRange
    ): Boolean {
        val id = ship.id
        val dirty = dirtySections.get(id)
        if (dirty != null) {
            val affected = lightAffectedSections(level, ship, dirty, sectionsY)
            val chunks = Long2ObjectOpenHashMap<LevelChunk>()
            var iterator = affected.iterator()
            while (iterator.hasNext()) {
                val key = iterator.nextLong()
                val chunkKey = ChunkPos.asLong(SectionPos.x(key), SectionPos.z(key))
                if (chunks.containsKey(chunkKey)) continue
                chunks.put(chunkKey, level.chunkSource.getChunkNow(SectionPos.x(key), SectionPos.z(key)) ?: return false)
            }
            iterator = affected.iterator()
            while (iterator.hasNext()) {
                val key = iterator.nextLong()
                val chunk = chunks.get(ChunkPos.asLong(SectionPos.x(key), SectionPos.z(key)))
                val section = writeSection(level, chunk, SectionPos.y(key), revision)
                if (section == null) {
                    snapshot.remove(key, revision)
                } else if (snapshot.sections.get(key)?.bytes?.contentEquals(section.bytes) != true) {
                    snapshot.put(key, section)
                }
            }
            dirtySections.remove(id)
        }
        snapshot.revision = revision
        snapshot.shipAABB = aabbOf(ship)
        snapshot.lastUsedTick = tick
        return true
    }

    private fun lightAffectedSections(
        level: ServerLevel, ship: ServerShip, dirty: LongOpenHashSet, sectionsY: IntRange
    ): LongOpenHashSet {
        val affected = LongOpenHashSet()
        val iterator = dirty.iterator()
        while (iterator.hasNext()) {
            val key = iterator.nextLong()
            val x = SectionPos.x(key)
            val y = SectionPos.y(key)
            val z = SectionPos.z(key)
            val bottom = max(level.minSection, min(sectionsY.first, y - 1))
            val top = min(level.maxSection - 1, y + 1)
            for (dx in -1..1) for (dz in -1..1) {
                if ((dx != 0 || dz != 0) && !ship.activeChunksSet.contains(x + dx, z + dz)) continue
                for (sy in bottom..top) affected.add(SectionPos.asLong(x + dx, sy, z + dz))
            }
        }
        return affected
    }

    private fun readSavedChunk(chunkMap: ChunkMap, pos: ChunkPos): CompletableFuture<Optional<CompoundTag>> =
        (chunkMap as? ChunkMapAccessor)?.callReadChunk(pos) ?: chunkMap.read(pos)

    private fun parseSavedChunk(
        id: Long, tag: CompoundTag, chunkX: Int, chunkZ: Int, sectionsY: IntRange, biomes: Registry<Biome>
    ): List<ParsedSection> {
        val sections = ArrayList<DistantShipSnapshots.Section>()
        try {
            DistantShipSnapshots.sectionsFromSavedChunk(
                tag, chunkX, chunkZ, sectionsY.first, sectionsY.last, biomes, sections
            )
        } catch (e: Exception) {
            logger.warn("Could not decode saved chunk [{}, {}] of ship {}", chunkX, chunkZ, id, e)
            return emptyList()
        }
        return sections.map {
            ParsedSection(
                SectionPos.asLong(it.x, it.y, it.z), DistantShipSnapshots.encodeSection(it), it.blocks != null
            )
        }
    }

    private fun store(id: Long, snapshot: Snapshot): Snapshot {
        readFailures.remove(id)
        retryAfterTick.remove(id)
        snapshots.put(id, snapshot)
        return snapshot
    }

    private fun scheduleReadRetry(id: Long) {
        val earlierFailures = readFailures.addTo(id, 1)
        val delay = min(MAX_RETRY_DELAY_TICKS, INITIAL_RETRY_DELAY_TICKS shl min(earlierFailures, 6))
        retryAfterTick.put(id, tick + delay)
    }

    /** The section Y range a snapshot of [ship] covers: its blocks, and one section around them for light. */
    private fun sectionRange(level: ServerLevel, ship: ServerShip): IntRange {
        val shipAABB = ship.shipAABB
        val minY = max(level.minSection, ((shipAABB?.minY() ?: level.minBuildHeight) shr 4) - 1)
        val maxY = min(level.maxSection - 1, ((shipAABB?.maxY() ?: (level.maxBuildHeight - 1)) shr 4) + 1)
        return minY..maxY
    }

    private fun writeLoadedSections(
        level: ServerLevel, chunk: LevelChunk, sectionsY: IntRange, revision: Int, out: Snapshot
    ) {
        for (y in sectionsY) {
            val section = writeSection(level, chunk, y, revision) ?: continue
            out.put(SectionPos.asLong(chunk.pos.x, y, chunk.pos.z), section)
        }
    }

    private fun writeSection(level: ServerLevel, chunk: LevelChunk, y: Int, revision: Int): SectionEntry? {
        val section = chunk.getSection(level.getSectionIndexFromSectionY(y)).takeIf { !it.hasOnlyAir() }
        val pos = SectionPos.of(chunk.pos.x, y, chunk.pos.z)
        val block = level.lightEngine.getLayerListener(LightLayer.BLOCK).getDataLayerData(pos)?.copy()?.data
        val sky = level.lightEngine.getLayerListener(LightLayer.SKY).getDataLayerData(pos)?.copy()?.data
        if (section == null && block == null && sky == null) return null
        val entry = DistantShipSnapshots.Section(chunk.pos.x, y, chunk.pos.z, section, block, sky)
        return SectionEntry(DistantShipSnapshots.encodeSection(entry), section != null, revision)
    }

    private fun evictSnapshots() {
        val iterator = snapshots.long2ObjectEntrySet().iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (tick - entry.value.lastUsedTick > SNAPSHOT_IDLE_TICKS) {
                dirtySections.remove(entry.longKey)
                iterator.remove()
            }
        }
    }

    private fun aabbOf(ship: ServerShip): IntArray {
        val aabb = ship.shipAABB ?: return IntArray(6)
        return intArrayOf(aabb.minX(), aabb.minY(), aabb.minZ(), aabb.maxX(), aabb.maxY(), aabb.maxZ())
    }

    private fun writeTransform(transform: ShipTransform, out: DoubleArray) {
        val position = transform.position
        val rotation = transform.rotation
        val scaling = transform.scaling
        val positionInModel = transform.positionInModel
        out[DistantShipTransforms.POSITION] = position.x()
        out[DistantShipTransforms.POSITION + 1] = position.y()
        out[DistantShipTransforms.POSITION + 2] = position.z()
        out[DistantShipTransforms.ROTATION] = rotation.x()
        out[DistantShipTransforms.ROTATION + 1] = rotation.y()
        out[DistantShipTransforms.ROTATION + 2] = rotation.z()
        out[DistantShipTransforms.ROTATION + 3] = rotation.w()
        out[DistantShipTransforms.SCALING] = scaling.x()
        out[DistantShipTransforms.SCALING + 1] = scaling.y()
        out[DistantShipTransforms.SCALING + 2] = scaling.z()
        out[DistantShipTransforms.POSITION_IN_MODEL] = positionInModel.x()
        out[DistantShipTransforms.POSITION_IN_MODEL + 1] = positionInModel.y()
        out[DistantShipTransforms.POSITION_IN_MODEL + 2] = positionInModel.z()
    }

    private fun sendMessage(player: ServerPlayer, packet: Any) {
        val target = player.playerWrapper
        when (packet) {
            is PacketDistantShip -> VsMessages.DISTANT_SHIP.sendToClient(target, packet)
            is PacketDistantShipSections -> VsMessages.DISTANT_SHIP_SECTIONS.sendToClient(target, packet)
            is PacketDistantShipTransforms -> VsMessages.DISTANT_SHIP_TRANSFORMS.sendToClient(target, packet)
            is PacketRemoveDistantShips -> VsMessages.REMOVE_DISTANT_SHIPS.sendToClient(target, packet)
            else -> error("Not a distant ship message: ${packet::class.java.name}")
        }
    }
}
