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

    private const val MIN_DEFAULT_MAX_RENDER_DISTANCE = 32 * 16
    private const val PRELOAD_HYSTERESIS = 16.0
    private const val SNAPSHOT_IDLE_TICKS = 20L * 60
    private const val MAX_CONCURRENT_READS = 8
    private const val MAX_PENDING_INSPECTIONS_PER_TICK = 16
    private const val INITIAL_RETRY_DELAY_TICKS = 20L
    private const val MAX_RETRY_DELAY_TICKS = 20L * 30
    private const val TRANSFORM_EPSILON = 1.0e-4

    private class SectionEntry(val bytes: ByteArray, val hasBlocks: Boolean, val revision: Int)

        val transform = DoubleArray(DistantShipTransforms.SIZE)
    private class Snapshot(var revision: Int, var shipAABB: IntArray, var lastUsedTick: Long) {
        val baseRevision = revision
        val sections = Long2ObjectOpenHashMap<SectionEntry>()
        val removedAt = Long2IntOpenHashMap()
        var bytes = 0L
            private set
        private var blockSections = 0

        val hasBlocks get() = blockSections > 0

        fun put(key: Long, entry: SectionEntry) {
            sections.put(key, entry)?.let(::forget)
            bytes += entry.bytes.size
            if (entry.hasBlocks) blockSections++
            removedAt.remove(key)
        }

        fun remove(key: Long, revision: Int) {
            forget(sections.remove(key) ?: return)
            removedAt.put(key, revision)
        }

        private fun forget(entry: SectionEntry) {
            bytes -= entry.bytes.size
            if (entry.hasBlocks) blockSections--
        }

        fun full(): ByteArray = DistantShipSnapshots.assemble(sections.values.map { it.bytes })

        fun changedSince(revision: Int): ByteArray =
            DistantShipSnapshots.assemble(sections.values.filter { it.revision > revision }.map { it.bytes })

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
    }

    private class SavedChunkData(val chunkX: Int, val chunkZ: Int, val tag: CompoundTag)

    private class RemoteClientState {
        var clientViewDistance = 0
        var renderDistantShips = false
        var clientDimension: String? = null
        var sentDimension: String? = null
        var byteCredits = Long.MIN_VALUE
        val sent = Long2ObjectOpenHashMap<SentShip>()
        val pending = LongLinkedOpenHashSet()
        val unavailable = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE) }
    }

    private val players = HashMap<UUID, RemoteClientState>()
    private val snapshots = Long2ObjectOpenHashMap<Snapshot>()
    private val revisions = Long2IntOpenHashMap()
    private val changedShips = Long2LongOpenHashMap()
    private val dirtySections = Long2ObjectOpenHashMap<LongOpenHashSet>()
    private val reading = Long2ObjectOpenHashMap<CompletableFuture<*>>()
    private val readFailures = Long2IntOpenHashMap()
    private val retryAfterTick = Long2LongOpenHashMap()
    /** The server's tick count; 0 before the first tick. */
    private val tick: Long get() = server?.tickCount?.toLong() ?: 0L
    private var lastMaxSnapshotKilobytes = -1
    private var server: MinecraftServer? = null
    internal var packetSender: (ServerPlayer, Any) -> Unit = ::sendMessage
    internal var backgroundExecutor: Executor = Util.backgroundExecutor()

    private fun clearCachedState() {
        snapshots.clear()
        revisions.clear()
        changedShips.clear()
        dirtySections.clear()
        reading.values.forEach { it.cancel(false) }
        reading.clear()
        readFailures.clear()
        retryAfterTick.clear()
    }

    private fun resetState() {
        players.clear()
        clearCachedState()
        lastMaxSnapshotKilobytes = -1
    }

    internal fun resetForTest() {
        resetState()
        server = null
        packetSender = ::sendMessage
        backgroundExecutor = Util.backgroundExecutor()
    }

    fun setRenderDistance(player: ServerPlayer, viewDistance: Int, renderDistantShips: Boolean, dimension: String) {
        if (viewDistance <= 0) {
            player.connection.disconnect(Component.literal("Invalid ship render distance: $viewDistance"))
            return
        }
        val state = players.getOrPut(player.uuid) { RemoteClientState() }
        state.clientViewDistance = viewDistance
        state.renderDistantShips = renderDistantShips
        state.clientDimension = dimension
    }

    @JvmStatic
    fun onBlockChanged(level: Level, pos: BlockPos) {
        if (level !is ServerLevel || (players.isEmpty() && snapshots.isEmpty())) return
        val chunkX = pos.x shr 4
        val chunkZ = pos.z shr 4
        if (!VS2ChunkAllocator.isChunkInShipyardCompanion(chunkX, chunkZ)) return
        val ship = level.shipObjectWorld.allShips.getByChunkPos(chunkX, chunkZ, level.dimensionId) ?: return
        val id = ship.id
        if (players.isEmpty()) {
            snapshots.remove(id)
            dirtySections.remove(id)
            revisions.addTo(id, 1)
            return
        }
        if (snapshots.containsKey(id) || reading.containsKey(id)) {
            dirtySections.getOrPut(id) { LongOpenHashSet() }.add(SectionPos.asLong(pos))
        }
        if (!changedShips.containsKey(id)) changedShips.put(id, tick)
    }

    @JvmStatic
    fun onShipDeleted(shipId: Long) {
        val server = server ?: return
        if (!server.isSameThread) {
            server.execute { onShipDeleted(shipId) }
            return
        }
        snapshots.remove(shipId)
        revisions.remove(shipId)
        changedShips.remove(shipId)
        dirtySections.remove(shipId)
        reading.remove(shipId)?.cancel(false)
        readFailures.remove(shipId)
        retryAfterTick.remove(shipId)
        for ((uuid, state) in players) {
            state.pending.remove(shipId)
            state.unavailable.remove(shipId)
            if (state.sent.remove(shipId) != null) {
                server.playerList.getPlayer(uuid)?.let { send(it, PacketRemoveDistantShips(longArrayOf(shipId))) }
            }
        }
    }

    @JvmStatic
    fun tick(server: MinecraftServer) {
        if (this.server != null && this.server !== server) {
            resetState()
        }
        this.server = server
        if (players.isEmpty()) {
            if (snapshots.isNotEmpty() || revisions.isNotEmpty() || changedShips.isNotEmpty()) clearCachedState()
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
                    server.playerList.getPlayer(uuid)?.let { send(it, PacketRemoveDistantShips(state.sent.keys.toLongArray())) }
                }
                state.sent.clear()
                state.pending.clear()
                state.unavailable.clear()
                state.byteCredits = Long.MIN_VALUE
            }
            clearCachedState()
            return
        }

        val effectiveMaxSnapshotKb = VSGameConfig.SERVER.DistantShips.maxSnapshotKilobytes
        if (lastMaxSnapshotKilobytes != effectiveMaxSnapshotKb) {
            if (lastMaxSnapshotKilobytes >= 0) {
                for (state in players.values) {
                    state.unavailable.clear()
                    val sentIterator = state.sent.keys.iterator()
                    while (sentIterator.hasNext()) {
                        val id = sentIterator.nextLong()
                        val snapshot = snapshots.get(id)
                        if (snapshot != null && !isSendable(snapshot)) state.pending.addAndMoveToFirst(id)
                    }
                }
            }
            lastMaxSnapshotKilobytes = effectiveMaxSnapshotKb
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
            state.sent.clear()
            state.pending.clear()
            state.unavailable.clear()
            state.byteCredits = Long.MIN_VALUE
            state.sentDimension = dimension
        }
        if (state.clientDimension != dimension || !state.renderDistantShips) {
            if (state.sent.isNotEmpty()) {
                send(player, PacketRemoveDistantShips(state.sent.keys.toLongArray()))
                state.sent.clear()
            }
            state.pending.clear()
            state.unavailable.clear()
            state.byteCredits = Long.MIN_VALUE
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

    private fun effectiveMaxSnapshotBytes(): Long =
        VSGameConfig.SERVER.DistantShips.maxSnapshotKilobytes.toLong() * 1024L

    private fun isSendable(snapshot: Snapshot): Boolean =
        snapshot.hasBlocks && snapshot.bytes <= effectiveMaxSnapshotBytes()

    private fun effectiveMaxBytesPerTick(): Long =
        VSGameConfig.SERVER.DistantShips.maxKilobytesPerPlayerPerTick.toLong() * 1024L

    private fun effectiveMaxRenderDistance(server: MinecraftServer): Int {
        val configured = VSGameConfig.SERVER.DistantShips.maxRenderDistance
        if (configured > 0) return configured
        if (LoadedMods.distantHorizons) {
            val lodDistance = DhServerConfig.maxLodDistanceBlocks()
            if (lodDistance > 0) return lodDistance
        }
        return max(MIN_DEFAULT_MAX_RENDER_DISTANCE, server.playerList.viewDistance * 16)
    }

    private fun shipsInShell(
        level: ServerLevel, dimension: String, x: Double, y: Double, z: Double, innerRadius: Double, outerRadius: Double
    ): Sequence<ServerShip> {
        val ships = level.shipObjectWorld.allShips
        val r = outerRadius
        val h = min(innerRadius / sqrt(3.0), r)
        val boxes = if (h <= 0.0) {
            listOf(AABBd(-r, -r, -r, r, r, r))
        } else {
            listOf(
                AABBd(-r, h, -r, r, r, r),   // above the inner cube
                AABBd(-r, -r, -r, r, -h, r), // below
                AABBd(h, -h, -r, r, h, r),   // +x side
                AABBd(-r, -h, -r, -h, h, r), // -x side
                AABBd(-h, -h, h, h, h, r),   // +z side
                AABBd(-h, -h, -r, h, h, -h), // -z side
            )
        }
        return boxes.asSequence().flatMap { box ->
            ships.getIntersecting(box.translate(x, y, z), dimension).asSequence()
        }
    }

    /** Find the ships this player should have as distant ships. */
    private fun reevaluate(player: ServerPlayer, level: ServerLevel, state: RemoteClientState, distance: Int) {
        val dimension = level.dimensionId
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
        for (ship in shipsInShell(level, dimension, x, y, z, max(0.0, preload - PRELOAD_HYSTERESIS), removalDistance.toDouble())) {
            if (ship.shipAABB == null || !visited.add(ship.id)) continue
            val id = ship.id
            val shipDistance = ship.worldAABB.signedDistanceTo(position)
            val isSent = state.sent.containsKey(id)
            val inRange = shipDistance <= if (isSent) removalDistance else distance
            val needed = !known.contains(id) || shipDistance >= if (isSent) preload - PRELOAD_HYSTERESIS else preload
            if (inRange && needed) {
                val currentRev = revisions.get(id)
                if (state.unavailable.get(id) == currentRev) {
                    retainedUnavailable.add(id)
                    continue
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
        if (!removed.isEmpty) send(player, PacketRemoveDistantShips(removed.toLongArray()))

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
        var budget = VSGameConfig.SERVER.DistantShips.snapshotsPerPlayerPerTick
        var sentCount = 0
        var inspected = 0
        val maxInspections = max(MAX_PENDING_INSPECTIONS_PER_TICK, budget * 4)
        val removed = LongArrayList()
        val deferred = LongArrayList()
        val iterator = state.pending.iterator()
        while (budget > 0 && state.byteCredits > 0L && inspected < maxInspections && iterator.hasNext()) {
            inspected++
            val id = iterator.nextLong()
            val ship = level.shipObjectWorld.allShips.getById(id)
            if (ship == null || ship.shipAABB == null) {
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
            if (!isSendable(snapshot)) {
                iterator.remove()
                state.unavailable.put(id, snapshot.revision)
                if (state.sent.remove(id) != null) removed.add(id)
                continue
            }
            val sentShip = state.sent.get(id)
            if (sentShip != null && sentShip.revision == snapshot.revision) {
                iterator.remove()
                continue
            }
            val delta = if (sentShip != null && sentShip.revision >= snapshot.baseRevision) {
                PacketDistantShipSections(
                    id, level.dimensionId, sentShip.revision, snapshot.revision, snapshot.shipAABB,
                    snapshot.changedSince(sentShip.revision), snapshot.removedSince(sentShip.revision)
                )
            } else null
            val packetBytes = delta?.let { it.sections.size + it.removedSections.size * 8L } ?: snapshot.bytes
            if (sentCount > 0 && packetBytes > state.byteCredits) {
                break
            }
            iterator.remove()
            state.unavailable.remove(id)
            if (delta != null) {
                sentShip!!.revision = snapshot.revision
                send(player, delta)
            } else {
                val newSent = SentShip(snapshot.revision)
                writeTransform(ship.transform, newSent.transform)
                state.sent.put(id, newSent)
                send(
                    player,
                    PacketDistantShip(
                        id, level.dimensionId, snapshot.revision, snapshot.shipAABB, newSent.transform.copyOf(),
                        VSGameConfig.SERVER.DistantShips.transformUpdateIntervalTicks, snapshot.full()
                    )
                )
            }
            state.byteCredits -= packetBytes
            sentCount++
            budget--
        }
        for (i in 0 until deferred.size) {
            state.pending.add(deferred.getLong(i))
        }
        if (!removed.isEmpty) {
            send(player, PacketRemoveDistantShips(removed.toLongArray()))
        }
    }

    private fun sendTransforms(player: ServerPlayer, level: ServerLevel, state: RemoteClientState) {
        if (state.sent.isEmpty()) return
        val ids = LongArrayList()
        val values = DoubleArrayList()
        val scratch = DoubleArray(DistantShipTransforms.SIZE)
        for (entry in state.sent.long2ObjectEntrySet()) {
            val ship = level.shipObjectWorld.allShips.getById(entry.longKey) ?: continue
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
            send(
                player,
                PacketDistantShipTransforms(
                    level.dimensionId, VSGameConfig.SERVER.DistantShips.transformUpdateIntervalTicks, ids.toLongArray(), values.toDoubleArray()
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
        val id = ship.id
        val revision = revisions.get(id)
        val cached = snapshots.get(id)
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
            val snapshot = Snapshot(revision, aabbOf(ship), tick)
            for (i in 0 until chunks.size) {
                val key = chunks.getLong(i)
                val chunk = level.chunkSource.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) ?: continue
                writeLoadedSections(level, chunk, sectionsY, revision, snapshot)
            }
            return store(id, snapshot)
        }

        if (reading.size >= MAX_CONCURRENT_READS) return null
        val reads = HashMap<Long, CompletableFuture<Optional<CompoundTag>>>()
        try {
            val chunkMap = level.chunkSource.chunkMap
            for (i in 0 until missing.size) {
                val key = missing.getLong(i)
                reads[key] = readSavedChunk(chunkMap, ChunkPos(key))
            }
        } catch (e: Exception) {
            logger.warn("Could not start reading the chunks of ship {} for distant rendering", id, e)
            scheduleReadRetry(id)
            return null
        }
        val readAll = CompletableFuture.allOf(*reads.values.toTypedArray())
        reading.put(id, readAll)
        readAll.whenComplete { _, error ->
            level.server.execute {
                if (reading.get(id) !== readAll) return@execute // cleared or deleted meanwhile
                reading.remove(id)
                if (error != null) {
                    logger.warn("Could not read the chunks of ship {} for distant rendering", id, error)
                    scheduleReadRetry(id)
                    return@execute
                }
                val latest = level.shipObjectWorld.allShips.getById(id) ?: return@execute
                val builtRevision = revisions.get(id)
                dirtySections.remove(id)
                val snapshot = Snapshot(builtRevision, aabbOf(latest), tick)
                val savedChunks = ArrayList<SavedChunkData>()
                for (i in 0 until chunks.size) {
                    val key = chunks.getLong(i)
                    val chunkX = ChunkPos.getX(key)
                    val chunkZ = ChunkPos.getZ(key)
                    val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ)
                    if (chunk != null) {
                        writeLoadedSections(level, chunk, sectionsY, builtRevision, snapshot)
                        continue
                    }
                    val tag = reads[key]?.getNow(Optional.empty())?.orElse(null) ?: continue
                    savedChunks.add(SavedChunkData(chunkX, chunkZ, tag))
                }
                if (savedChunks.isEmpty()) {
                    store(id, snapshot)
                    return@execute
                }
                parseSavedChunksAsync(level, id, snapshot, sectionsY, savedChunks)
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

    private fun parseSavedChunksAsync(
        level: ServerLevel, id: Long, snapshot: Snapshot, sectionsY: IntRange, savedChunks: List<SavedChunkData>
    ) {
        val biomes = level.registryAccess().registryOrThrow(Registries.BIOME)
        val revision = snapshot.revision
        val parse = try {
            CompletableFuture.supplyAsync({
                val sections = ArrayList<DistantShipSnapshots.Section>()
                for (saved in savedChunks) {
                    try {
                        DistantShipSnapshots.sectionsFromSavedChunk(
                            saved.tag, saved.chunkX, saved.chunkZ, sectionsY.first, sectionsY.last, biomes, sections
                        )
                    } catch (e: Exception) {
                        logger.warn(
                            "Could not decode saved chunk [{}, {}] of ship {}", saved.chunkX, saved.chunkZ, id, e
                        )
                    }
                }
                sections.map { section ->
                    SectionPos.asLong(section.x, section.y, section.z) to
                        SectionEntry(DistantShipSnapshots.encodeSection(section), section.blocks != null, revision)
                }
            }, backgroundExecutor)
        } catch (e: Exception) {
            logger.warn("Could not schedule reading the saved chunks of ship {}", id, e)
            scheduleReadRetry(id)
            return
        }
        reading.put(id, parse)
        parse.whenComplete { sections, error ->
            level.server.execute {
                if (reading.get(id) !== parse) return@execute // cleared or deleted meanwhile
                reading.remove(id)
                if (error != null) {
                    logger.warn("Could not read the saved chunks of ship {}", id, error)
                    scheduleReadRetry(id)
                    return@execute
                }
                if (level.shipObjectWorld.allShips.getById(id) == null) return@execute
                for ((key, section) in sections) {
                    if (!snapshot.sections.containsKey(key)) snapshot.put(key, section)
                }
                store(id, snapshot)
            }
        }
    }

    private fun store(id: Long, snapshot: Snapshot): Snapshot {
        readFailures.remove(id)
        retryAfterTick.remove(id)
        if (snapshot.hasBlocks && !isSendable(snapshot)) {
            logger.debug("Ship {} is too big to send as a distant ship ({} KB)", id, snapshot.bytes / 1024)
        }
        snapshots.put(id, snapshot)
        return snapshot
    }

    private fun scheduleReadRetry(id: Long) {
        val failures = readFailures.addTo(id, 1) + 1
        val delay = min(MAX_RETRY_DELAY_TICKS, INITIAL_RETRY_DELAY_TICKS shl min(failures - 1, 6))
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
            if (tick - iterator.next().value.lastUsedTick > SNAPSHOT_IDLE_TICKS) iterator.remove()
        }
        if (players.isEmpty()) {
            clearCachedState()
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

    private fun send(player: ServerPlayer, packet: Any) {
        packetSender(player, packet)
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
