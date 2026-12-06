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
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ChunkMap
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import org.apache.logging.log4j.LogManager
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipTransform
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.core.impl.networking.simple.SimplePacket
import org.valkyrienskies.mod.common.VS2ChunkAllocator
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.networking.DistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketDistantShip
import org.valkyrienskies.mod.common.networking.PacketDistantShipTransforms
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.vsCore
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

    internal const val MAX_ALLOWED_SNAPSHOT_KILOBYTES = 8192
    private const val DEFAULT_SINGLEPLAYER_MAX_RENDER_DISTANCE = 8192
    private const val REEVALUATE_INTERVAL_TICKS = 10
    private const val DISTANCE_HYSTERESIS = 64.0
    private const val PRELOAD_HYSTERESIS = 16.0
    private const val SNAPSHOT_IDLE_TICKS = 20L * 60
    private const val MAX_CONCURRENT_READS = 8
    private const val MAX_CONCURRENT_ENCODES = 8
    private const val MAX_PENDING_INSPECTIONS_PER_TICK = 16
    private const val INITIAL_RETRY_DELAY_TICKS = 20L
    private const val MAX_RETRY_DELAY_TICKS = 20L * 30
    private const val TRANSFORM_EPSILON = 1.0e-4

    private class Snapshot(val revision: Int, val shipAABB: IntArray, val blocks: ByteArray?, var lastUsedTick: Long)

    private class SentShip(val revision: Int) {
        val transform = DoubleArray(DistantShipTransforms.SIZE)
    }

    private class CapturedLoadedSection(
        val x: Int, val y: Int, val z: Int,
        val states: PalettedContainer<BlockState>?,
        val blockLight: ByteArray?,
        val skyLight: ByteArray?,
    )

    private class SavedChunkData(val chunkX: Int, val chunkZ: Int, val tag: CompoundTag)

    private class PlayerState {
        var requestedBlocks = 0
        var clientDimension: String? = null
        var sentDimension: String? = null
        var byteCredits = Long.MIN_VALUE
        val sent = Long2ObjectOpenHashMap<SentShip>()
        val pending = LongLinkedOpenHashSet()
        val unavailable = Long2IntOpenHashMap().apply { defaultReturnValue(Int.MIN_VALUE) }
    }

    private val players = HashMap<UUID, PlayerState>()
    private val snapshots = Long2ObjectOpenHashMap<Snapshot>()
    private val revisions = Long2IntOpenHashMap()
    private val changedShips = Long2LongOpenHashMap()
    private val reading = LongOpenHashSet()
    private val encoding = LongOpenHashSet()
    private val readFailures = Long2IntOpenHashMap()
    private val retryAfterTick = Long2LongOpenHashMap()
    private var tick = 0L
    private var cacheEpoch = 0L
    private var lastMaxSnapshotKilobytes = -1
    private var server: MinecraftServer? = null
    internal var packetSender: (ServerPlayer, SimplePacket) -> Unit = { player, packet ->
        vsCore.simplePacketNetworking.sendToClient(packet, player.playerWrapper)
    }
    internal var backgroundExecutor: Executor = Util.backgroundExecutor()

    private fun clearCachedState() {
        cacheEpoch++
        snapshots.clear()
        revisions.clear()
        changedShips.clear()
        reading.clear()
        encoding.clear()
        readFailures.clear()
        retryAfterTick.clear()
    }

    private fun resetState() {
        players.clear()
        clearCachedState()
        tick = 0L
        lastMaxSnapshotKilobytes = -1
    }

    internal fun resetForTest() {
        resetState()
        server = null
        packetSender = { player, packet ->
            vsCore.simplePacketNetworking.sendToClient(packet, player.playerWrapper)
        }
        backgroundExecutor = Util.backgroundExecutor()
    }

    fun setRenderDistance(player: ServerPlayer, blocks: Int, dimension: String) {
        val state = players.getOrPut(player.uuid) { PlayerState() }
        state.requestedBlocks = blocks.coerceIn(0, 65536)
        state.clientDimension = dimension
    }

    @JvmStatic
    fun onBlockChanged(level: Level, pos: BlockPos) {
        if (level !is ServerLevel || (players.isEmpty() && snapshots.isEmpty())) return
        val chunkX = pos.x shr 4
        val chunkZ = pos.z shr 4
        if (!VS2ChunkAllocator.isChunkInShipyardCompanion(chunkX, chunkZ)) return
        val ship = level.shipObjectWorld.allShips.getByChunkPos(chunkX, chunkZ, level.dimensionId) ?: return
        if (players.isEmpty()) {
            snapshots.remove(ship.id)
            revisions.addTo(ship.id, 1)
            return
        }
        if (!changedShips.containsKey(ship.id)) changedShips.put(ship.id, tick)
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
        reading.remove(shipId)
        encoding.remove(shipId)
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
        tick++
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

        val config = VSGameConfig.SERVER.DistantShips
        if (!config.enabled) {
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

        val effectiveMaxSnapshotKb = config.maxSnapshotKilobytes.coerceIn(16, MAX_ALLOWED_SNAPSHOT_KILOBYTES)
        if (lastMaxSnapshotKilobytes != effectiveMaxSnapshotKb) {
            if (lastMaxSnapshotKilobytes >= 0) {
                val maxBytes = effectiveMaxSnapshotBytes(config)
                val evicted = LongOpenHashSet()
                val snapshotIterator = snapshots.long2ObjectEntrySet().iterator()
                while (snapshotIterator.hasNext()) {
                    val entry = snapshotIterator.next()
                    val blocks = entry.value.blocks
                    if (blocks == null || blocks.size > maxBytes) {
                        evicted.add(entry.longKey)
                        snapshotIterator.remove()
                    }
                }
                for (state in players.values) {
                    state.unavailable.clear()
                    val evictedIterator = evicted.iterator()
                    while (evictedIterator.hasNext()) {
                        val id = evictedIterator.nextLong()
                        if (state.sent.containsKey(id)) {
                            state.pending.addAndMoveToFirst(id)
                        }
                    }
                }
            }
            lastMaxSnapshotKilobytes = effectiveMaxSnapshotKb
        }

        applyBlockChanges(config.blockUpdateDelayTicks)
        for (player in server.playerList.players) {
            val state = players[player.uuid] ?: continue
            tickPlayer(player, state, config)
        }
        if (tick % 200 == 0L) evictSnapshots()
    }

    private fun tickPlayer(player: ServerPlayer, state: PlayerState, config: VSGameConfig.Server.DISTANT_SHIPS) {
        val level = player.serverLevel()
        val dimension = level.dimensionId
        if (state.sentDimension != dimension) {
            state.sent.clear()
            state.pending.clear()
            state.unavailable.clear()
            state.byteCredits = Long.MIN_VALUE
            state.sentDimension = dimension
        }
        val distance = min(state.requestedBlocks, effectiveMaxRenderDistance(level.server, config)).toDouble()
        if (state.clientDimension != dimension || distance <= 0.0) {
            if (state.sent.isNotEmpty()) {
                send(player, PacketRemoveDistantShips(state.sent.keys.toLongArray()))
                state.sent.clear()
            }
            state.pending.clear()
            state.unavailable.clear()
            state.byteCredits = Long.MIN_VALUE
            return
        }

        val maxBytesPerTick = effectiveMaxBytesPerTick(config)
        state.byteCredits = if (state.byteCredits == Long.MIN_VALUE) {
            maxBytesPerTick
        } else {
            min(maxBytesPerTick, state.byteCredits + maxBytesPerTick)
        }

        val phase = player.id.toLong()
        if ((tick + phase) % REEVALUATE_INTERVAL_TICKS == 0L) reevaluate(player, level, state, distance)
        sendPending(player, level, state, config)
        if ((tick + phase) % transformIntervalTicks() == 0L) sendTransforms(player, level, state)
    }

    private fun effectiveMaxSnapshotBytes(config: VSGameConfig.Server.DISTANT_SHIPS): Long =
        config.maxSnapshotKilobytes.coerceIn(16, MAX_ALLOWED_SNAPSHOT_KILOBYTES).toLong() * 1024L

    private fun effectiveMaxBytesPerTick(config: VSGameConfig.Server.DISTANT_SHIPS): Long =
        config.maxKilobytesPerPlayerPerTick.coerceIn(16, MAX_ALLOWED_SNAPSHOT_KILOBYTES).toLong() * 1024L

    private fun effectiveMaxRenderDistance(server: MinecraftServer, config: VSGameConfig.Server.DISTANT_SHIPS): Int {
        if (config.maxRenderDistance > 0) return config.maxRenderDistance
        return if (server.isDedicatedServer) {
            max(0, server.playerList.viewDistance * 16)
        } else {
            DEFAULT_SINGLEPLAYER_MAX_RENDER_DISTANCE
        }
    }

    private fun transformIntervalTicks(): Int = max(1, VSGameConfig.SERVER.DistantShips.transformUpdateIntervalTicks)

    /** Find the ships this player should have as distant ships. */
    private fun reevaluate(player: ServerPlayer, level: ServerLevel, state: PlayerState, distance: Double) {
        val dimension = level.dimensionId
        val known = (player as PlayerKnownShipsDuck).vs_getKnownShips()
        val preload = max(16.0, VSCoreConfig.SERVER.shipLoadDistance * 0.75)
        val x = player.x
        val y = player.y
        val z = player.z
        val reach = distance + DISTANCE_HYSTERESIS
        val query = AABBd(x - reach, y - reach, z - reach, x + reach, y + reach, z + reach)

        val wanted = LongOpenHashSet()
        val retainedUnavailable = LongOpenHashSet()
        val added = ArrayList<Pair<Double, Long>>()
        for (ship in level.shipObjectWorld.allShips.getIntersecting(query, dimension)) {
            if (ship.shipAABB == null) continue
            val id = ship.id
            val shipDistance = distanceTo(ship.worldAABB, x, y, z)
            val isSent = state.sent.containsKey(id)
            val inRange = shipDistance <= if (isSent) reach else distance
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
        player: ServerPlayer, level: ServerLevel, state: PlayerState, config: VSGameConfig.Server.DISTANT_SHIPS
    ) {
        if (state.pending.isEmpty() || state.byteCredits <= 0L) return
        var budget = config.snapshotsPerPlayerPerTick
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
            val snapshot = snapshotFor(level, ship, config)
            if (snapshot == null) {
                iterator.remove()
                deferred.add(id)
                continue
            }
            val blocks = snapshot.blocks
            if (blocks == null) {
                iterator.remove()
                state.unavailable.put(id, snapshot.revision)
                if (state.sent.remove(id) != null) removed.add(id)
                continue
            }
            val packetBytes = blocks.size.toLong()
            if (sentCount > 0 && packetBytes > state.byteCredits) {
                break
            }
            iterator.remove()
            state.unavailable.remove(id)
            val sentShip = SentShip(snapshot.revision)
            writeTransform(ship.transform, sentShip.transform)
            state.sent.put(id, sentShip)
            send(
                player,
                PacketDistantShip(
                    id, level.dimensionId, snapshot.revision, snapshot.shipAABB, sentShip.transform.copyOf(),
                    transformIntervalTicks(), blocks
                )
            )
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

    private fun sendTransforms(player: ServerPlayer, level: ServerLevel, state: PlayerState) {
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
                    level.dimensionId, transformIntervalTicks(), ids.toLongArray(), values.toDoubleArray()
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
            snapshots.remove(id)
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
    private fun snapshotFor(level: ServerLevel, ship: ServerShip, config: VSGameConfig.Server.DISTANT_SHIPS): Snapshot? {
        val id = ship.id
        val revision = revisions.get(id)
        val cached = snapshots.get(id)
        if (cached != null && cached.revision == revision) {
            cached.lastUsedTick = tick
            return cached
        }
        if (reading.contains(id) || encoding.contains(id) ||
            (retryAfterTick.containsKey(id) && tick < retryAfterTick.get(id)) ||
            (reading.size >= MAX_CONCURRENT_READS && encoding.size >= MAX_CONCURRENT_ENCODES)
        ) {
            return null
        }

        val chunks = LongArrayList()
        ship.activeChunksSet.forEach { chunkX, chunkZ -> chunks.add(ChunkPos.asLong(chunkX, chunkZ)) }
        val shipAABB = ship.shipAABB
        val minY = max(level.minSection, ((shipAABB?.minY() ?: level.minBuildHeight) shr 4) - 1)
        val maxY = min(level.maxSection - 1, ((shipAABB?.maxY() ?: (level.maxBuildHeight - 1)) shr 4) + 1)
        val loaded = ArrayList<LevelChunk>()
        val missing = LongArrayList()
        for (i in 0 until chunks.size) {
            val key = chunks.getLong(i)
            val chunk = level.chunkSource.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key))
            if (chunk != null) loaded.add(chunk) else missing.add(key)
        }
        if (missing.isEmpty) {
            if (encoding.size >= MAX_CONCURRENT_ENCODES) return null
            val capturedLoaded = ArrayList<CapturedLoadedSection>()
            for (chunk in loaded) {
                captureLoadedSections(level, chunk, minY, maxY, capturedLoaded)
            }
            if (capturedLoaded.none { it.states != null }) {
                return storeEmpty(id, ship, revision)
            }
            val biomes = level.registryAccess().registryOrThrow(Registries.BIOME)
            encodeAndStoreAsync(level, id, revision, cacheEpoch, minY, maxY, biomes, capturedLoaded, emptyList())
            return snapshots.get(id)?.takeIf { it.revision == revision }
        }

        if (reading.size >= MAX_CONCURRENT_READS) return null
        val epoch = cacheEpoch
        reading.add(id)
        val reads = HashMap<Long, CompletableFuture<Optional<CompoundTag>>>()
        try {
            val chunkMap = level.chunkSource.chunkMap
            for (i in 0 until missing.size) {
                val key = missing.getLong(i)
                reads[key] = readSavedChunk(chunkMap, ChunkPos(key))
            }
        } catch (e: Exception) {
            reading.remove(id)
            logger.warn("Could not start reading the chunks of ship {} for distant rendering", id, e)
            scheduleReadRetry(id)
            return null
        }
        CompletableFuture.allOf(*reads.values.toTypedArray()).whenComplete { _, error ->
            level.server.execute {
                reading.remove(id)
                if (epoch != cacheEpoch) {
                    return@execute
                }
                if (error != null) {
                    logger.warn("Could not read the chunks of ship {} for distant rendering", id, error)
                    if (revisions.get(id) == revision) {
                        scheduleReadRetry(id)
                    }
                    return@execute
                }
                val latest = level.shipObjectWorld.allShips.getById(id)
                if (latest == null || revisions.get(id) != revision) {
                    return@execute
                }
                readFailures.remove(id)
                retryAfterTick.remove(id)
                val capturedLoaded = ArrayList<CapturedLoadedSection>()
                val savedChunks = ArrayList<SavedChunkData>()
                for (i in 0 until chunks.size) {
                    val key = chunks.getLong(i)
                    val chunkX = ChunkPos.getX(key)
                    val chunkZ = ChunkPos.getZ(key)
                    val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ)
                    if (chunk != null) {
                        captureLoadedSections(level, chunk, minY, maxY, capturedLoaded)
                        continue
                    }
                    val tag = reads[key]?.getNow(Optional.empty())?.orElse(null) ?: continue
                    savedChunks.add(SavedChunkData(chunkX, chunkZ, tag))
                }
                if (capturedLoaded.none { it.states != null } && savedChunks.isEmpty()) {
                    storeEmpty(id, latest, revision)
                    return@execute
                }
                val biomes = level.registryAccess().registryOrThrow(Registries.BIOME)
                encodeAndStoreAsync(level, id, revision, epoch, minY, maxY, biomes, capturedLoaded, savedChunks)
            }
        }
        return snapshots.get(id)?.takeIf { it.revision == revision }
    }

    private fun readSavedChunk(chunkMap: ChunkMap, pos: ChunkPos): CompletableFuture<Optional<CompoundTag>> =
        (chunkMap as? ChunkMapAccessor)?.callReadChunk(pos) ?: chunkMap.read(pos)

    private fun encodeAndStoreAsync(
        level: ServerLevel,
        id: Long,
        revision: Int,
        epoch: Long,
        minY: Int,
        maxY: Int,
        biomes: Registry<Biome>,
        capturedLoaded: List<CapturedLoadedSection>,
        savedChunks: List<SavedChunkData>
    ) {
        encoding.add(id)
        val encodeFuture = try {
            CompletableFuture.supplyAsync({
                val sections = ArrayList<DistantShipSnapshots.Section>(capturedLoaded.size + savedChunks.size)
                if (capturedLoaded.isNotEmpty()) {
                    val plains = biomes.getHolder(Biomes.PLAINS).orElseGet { biomes.holders().findFirst().orElseThrow() }
                    val biomeIdMap = biomes.asHolderIdMap()
                    for (entry in capturedLoaded) {
                        val blocks = entry.states?.let { states ->
                            val biomeContainer = PalettedContainer(
                                biomeIdMap, plains, PalettedContainer.Strategy.SECTION_BIOMES
                            )
                            LevelChunkSection(states, biomeContainer).takeIf { !it.hasOnlyAir() }
                        }
                        if (blocks != null || entry.blockLight != null || entry.skyLight != null) {
                            sections.add(
                                DistantShipSnapshots.Section(
                                    entry.x, entry.y, entry.z, blocks, entry.blockLight, entry.skyLight
                                )
                            )
                        }
                    }
                }
                for (saved in savedChunks) {
                    try {
                        DistantShipSnapshots.sectionsFromSavedChunk(
                            saved.tag, saved.chunkX, saved.chunkZ, minY, maxY, biomes, sections
                        )
                    } catch (e: Exception) {
                        logger.warn(
                            "Could not decode saved chunk [{}, {}] of ship {}", saved.chunkX, saved.chunkZ, id, e
                        )
                    }
                }
                if (sections.any { it.blocks != null }) DistantShipSnapshots.encode(sections) else null
            }, backgroundExecutor)
        } catch (e: Exception) {
            encoding.remove(id)
            logger.warn("Could not schedule distant ship snapshot encoding for ship {}", id, e)
            scheduleReadRetry(id)
            return
        }
        encodeFuture.whenComplete { encoded, error ->
            level.server.execute {
                encoding.remove(id)
                if (epoch != cacheEpoch) return@execute
                if (error != null) {
                    logger.warn("Could not encode distant ship {} snapshot", id, error)
                    if (revisions.get(id) == revision) {
                        scheduleReadRetry(id)
                    }
                    return@execute
                }
                val latest = level.shipObjectWorld.allShips.getById(id) ?: return@execute
                if (revisions.get(id) != revision) return@execute
                readFailures.remove(id)
                retryAfterTick.remove(id)
                val maxBytes = effectiveMaxSnapshotBytes(VSGameConfig.SERVER.DistantShips)
                val blocks = if (encoded != null && encoded.size.toLong() <= maxBytes) {
                    encoded
                } else {
                    if (encoded != null) {
                        logger.debug("Ship {} is too big to send as a distant ship ({} KB)", id, encoded.size / 1024)
                    }
                    null
                }
                snapshots.put(id, Snapshot(revision, aabbOf(latest), blocks, tick))
            }
        }
    }

    private fun storeEmpty(id: Long, ship: ServerShip, revision: Int): Snapshot {
        readFailures.remove(id)
        retryAfterTick.remove(id)
        val snapshot = Snapshot(revision, aabbOf(ship), null, tick)
        snapshots.put(id, snapshot)
        return snapshot
    }

    private fun scheduleReadRetry(id: Long) {
        val failures = readFailures.addTo(id, 1) + 1
        val delay = min(MAX_RETRY_DELAY_TICKS, INITIAL_RETRY_DELAY_TICKS shl min(failures - 1, 6))
        retryAfterTick.put(id, tick + delay)
    }

    /** Copy the blocks and light of sections [minY]..[maxY] of a loaded chunk for off-thread encoding. */
    private fun captureLoadedSections(
        level: ServerLevel, chunk: LevelChunk, minY: Int, maxY: Int, out: MutableList<CapturedLoadedSection>
    ) {
        val blockLight = level.lightEngine.getLayerListener(LightLayer.BLOCK)
        val skyLight = level.lightEngine.getLayerListener(LightLayer.SKY)
        for (y in minY..maxY) {
            val section = chunk.getSection(level.getSectionIndexFromSectionY(y))
            val states = if (!section.hasOnlyAir()) section.states.copy() else null
            val pos = SectionPos.of(chunk.pos.x, y, chunk.pos.z)
            val block = blockLight.getDataLayerData(pos)?.copy()?.data
            val sky = skyLight.getDataLayerData(pos)?.copy()?.data
            if (states != null || block != null || sky != null) {
                out.add(CapturedLoadedSection(chunk.pos.x, y, chunk.pos.z, states, block, sky))
            }
        }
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

    private fun distanceTo(aabb: AABBdc, x: Double, y: Double, z: Double): Double {
        val dx = max(max(aabb.minX() - x, 0.0), x - aabb.maxX())
        val dy = max(max(aabb.minY() - y, 0.0), y - aabb.maxY())
        val dz = max(max(aabb.minZ() - z, 0.0), z - aabb.maxZ())
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun send(player: ServerPlayer, packet: SimplePacket) {
        packetSender(player, packet)
    }
}
