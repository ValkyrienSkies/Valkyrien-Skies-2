package org.valkyrienskies.mod.common.assembly

import com.google.common.collect.HashBiMap
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.phys.AABB
import org.joml.primitives.AABBd
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.properties.ChunkClaim
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.core.util.pollUntilEmpty
import org.valkyrienskies.core.util.signedDistanceTo
import org.valkyrienskies.mod.api.vsApi
import org.valkyrienskies.mod.client.render.ShipRenderViews
import org.valkyrienskies.mod.common.assembly.AssemblyChunkHolds.Destination
import org.valkyrienskies.mod.common.assembly.DeferredShipPackets.Update
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.isChunkInShipyard
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.config.usesBatchedRenderer
import org.valkyrienskies.mod.common.config.usesTerrainChunkRenderer
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.networking.PacketRestartChunkUpdates
import org.valkyrienskies.mod.common.networking.PacketStopChunkUpdates
import org.valkyrienskies.mod.common.render.batched.DistantShips
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toMinecraft
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.compat.LoadedMods
import org.valkyrienskies.mod.compat.VSRenderer
import org.valkyrienskies.mod.compat.iris.IrisCompat
import org.valkyrienskies.mod.compat.sodium.SodiumCompat
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin
import org.valkyrienskies.mod.mixinducks.client.render.LevelRendererVanillaDuck
import org.valkyrienskies.mod.mixinducks.client.world.ClientChunkCacheDuck
import org.valkyrienskies.mod.mixinducks.feature.seamless_copy.SeamlessCopyClientPacketListenerDuck
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import org.valkyrienskies.mod.util.logger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.function.Supplier

/**
 * @see createNewShipWithBlocks
 * @see org.valkyrienskies.mod.mixin.feature.seamless_copy.MixinClientPacketListener
 */
class SeamlessChunksManager(private val listener: ClientPacketListener) {

    companion object {
        private val logger by logger()

        @JvmStatic
        fun get() = (Minecraft.getInstance()?.connection as? SeamlessCopyClientPacketListenerDuck)?.vs_getChunks()
    }

    private val modelOffsets = ConcurrentHashMap<Long, ShipModelOffset>()

    private val distantClaims = HashBiMap.create<Long, Long>()

    fun setModelOffset(claim: Long, offset: ShipModelOffset) {
        if (modelOffsets.put(claim, offset) == offset) return
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        distantClaims.inverse()[claim]?.let { DistantShips.invalidateModel(level, it) }
        val ship = loadedShipClaims[claim] ?: return
        val chunks = (level.chunkSource as? ClientChunkCacheDuck)?.`vs$getShipChunks`() ?: return
        ship.activeChunksSet.forEach { x, z ->
            val chunk = chunks[ChunkPos.asLong(x, z)] ?: return@forEach
            for (i in chunk.sections.indices) {
                if (chunk.sections[i].hasOnlyAir()) continue
                val y = chunk.getSectionYFromSectionIndex(i)
                minecraft.levelRenderer.setSectionDirty(x, y, z)
                ShipBatchRenderer.INSTANCE.markSectionDirty(ship.id, x, y, z)
            }
        }
    }

    fun trackDistantShip(id: Long, bounds: IntArray) {
        distantClaims.forcePut(id, ChunkClaim.getClaimThenToLong(bounds[0] shr 4, bounds[2] shr 4))
    }

    fun forgetDistantShips(ids: LongArray) {
        for (id in ids) {
            val claim = distantClaims.remove(id) ?: continue
            if (!loadedShipClaims.containsKey(claim)) modelOffsets.remove(claim)
        }
    }

    fun distantShipAt(pos: BlockPos): Long? =
        distantClaims.inverse()[ChunkClaim.getClaimThenToLong(pos.x shr 4, pos.z shr 4)]

    fun modelPosition(pos: BlockPos): BlockPos {
        if (modelOffsets.isEmpty()) return pos
        val offset = modelOffsets[ChunkClaim.getClaimThenToLong(pos.x shr 4, pos.z shr 4)] ?: return pos
        return pos.offset(offset.x, offset.y, offset.z)
    }

    private val shipQueuedUpdates = ConcurrentHashMap<ChunkClaim, ConcurrentLinkedQueue<Update>>()
    private val queuedUpdates = ConcurrentHashMap<ChunkPos, ConcurrentLinkedQueue<Update>>()
    private val loadedShipClaims = ConcurrentHashMap<Long, ClientShip>()
    private val stalledChunks = AssemblyChunkHolds()
    // Guard flag to prevent re-entrant throttling when drainDeferredBatch dispatches packets
    private var dispatching = false

    private val loadListener = vsApi.shipLoadEventClient.on { ev -> onShipLoad(ev.ship) }
    private val unloadListener = vsApi.shipUnloadEventClient.on { ev -> onShipUnload(ev.ship) }

    private fun onShipLoad(ship: ClientShip) {
        loadedShipClaims[ship.chunkClaim.toLong()] = ship
        releaseQueuedShipUpdates(ship.chunkClaim, "ship ID=${ship.id}")
        val player = Minecraft.getInstance().player
        if (player is PlayerKnownShipsDuck) {
            player.vs_addKnownShip(ship.id)
        }
    }

    private fun releaseQueuedShipUpdates(claim: ChunkClaim, reason: String) {
        val packets = shipQueuedUpdates.remove(claim)
        if (!packets.isNullOrEmpty()) {
            logger.debug("Executing ${packets.size} deferred updates for $reason at $claim")
            packets.pollUntilEmpty(deferredDispatch::add)
        }
    }

    private fun flushLoadedShipQueuedUpdates(level: ClientLevel?) {
        if (level == null || shipQueuedUpdates.isEmpty()) return

        for (ship in level.shipObjectWorld.loadedShips) {
            if (ship.chunkClaimDimension == level.dimensionId) {
                loadedShipClaims[ship.chunkClaim.toLong()] = ship
                releaseQueuedShipUpdates(ship.chunkClaim, "loaded ship claim reconciliation")
            }
        }
    }

    private fun isLoadedShipClaim(claim: ChunkClaim): Boolean =
        loadedShipClaims.containsKey(claim.toLong())

    // Drop any packets queued for a ship's claim once the ship goes away.
    // Without this, packets that arrived between the final tick-drain and
    // the unload event sit in shipQueuedUpdates forever — each new ship
    // allocates a fresh claim so they'd never be triggered — which both
    // bloats memory and costs hash lookups on every subsequent queue() call.
    private fun onShipUnload(ship: ClientShip) {
        val claim = ship.chunkClaim.toLong()
        if (!distantClaims.containsValue(claim)) modelOffsets.remove(claim)
        loadedShipClaims.remove(claim)
        shipQueuedUpdates.remove(ship.chunkClaim)
    }

    /** Called on the client game thread, in arrival order relative to the chunk packets it guards. */
    fun onStopUpdates(packet: PacketStopChunkUpdates) {
        val shipChunks = (Minecraft.getInstance().level?.chunkSource as? ClientChunkCacheDuck)?.`vs$getShipChunks`()
        stalledChunks.stop(packet.chunks.map { it.toMinecraft() }) { key ->
            shipChunks?.get(key)?.sections?.any { !it.hasOnlyAir() } == true
        }
    }

    fun clearDistantShips() {
        for (claim in distantClaims.values) {
            if (!loadedShipClaims.containsKey(claim)) modelOffsets.remove(claim)
        }
        distantClaims.clear()
    }

    fun onLevelChange() {
        clearDistantShips()
        stalledChunks.clear()
        queuedUpdates.clear()
        shipQueuedUpdates.clear()
        deferredDispatch.clear()
    }

    /** Called on the client game thread. */
    fun onRestartUpdates(packet: PacketRestartChunkUpdates) {
        val level = Minecraft.getInstance().level
        stalledChunks.restart(packet.chunks.map { it.toMinecraft() }, System.nanoTime(),
            { level?.isChunkInShipyard(it.x, it.z) != false }) { releaseChunk(level, it) }
    }

    private fun releaseChunk(level: ClientLevel?, pos: ChunkPos) {
        val packets = queuedUpdates.remove(pos) ?: return
        logger.debug("Executing ${packets.size} deferred updates at <${pos.x}, ${pos.z}>")
        if (level?.isChunkInShipyard(pos.x, pos.z) != false) {
            packets.pollUntilEmpty(deferredDispatch::add)
        } else {
            packets.pollUntilEmpty(::dispatch)
        }
    }

    private val BACKLOG_FAST_PATH = 10

    // Queue of packets waiting to be dispatched, processed in batches each frame
    private val deferredDispatch = DeferredShipPackets()

    /**
     * Number of chunk packets still waiting to reach the vanilla client packet handler.
     * Useful to tests that want to wait for true settle — a count of 0 here, combined
     * with the ship count matching the server's, means the client is caught up.
     */
    fun pendingDeferredCount(): Int = deferredDispatch.size

    fun pendingShipChunkUpdateCount(): Int =
        shipQueuedUpdates.values.sumOf { it.size }

    fun pendingStalledChunkUpdateCount(): Int =
        queuedUpdates.values.sumOf { it.size }

    fun pendingShipClaimCount(): Int = shipQueuedUpdates.size

    fun stalledChunkCount(): Int = stalledChunks.size
    val awaitingReplacement: Boolean get() = stalledChunks.awaitingReplacement
    fun isReplacement(ship: ClientShip): Boolean = stalledChunks.isReplacement(ship.chunkClaim.toLong())

    /**
     * True while {@link #drainDeferredBatch()} is running through its inner loop.
     * Per-chunk hot paths (notably MixinClientChunkCache.preLoadChunkFromPacket's
     * light-flush) can check this to defer expensive cleanup until the whole
     * batch has been applied, then run it once at the end of the drain.
     */
    @JvmField
    var inBulkDrain: Boolean = false

    /**
     * Called once per render frame from setupRender to process deferred chunk packets.
     * This is the ONLY place that drains the deferred queue, ensuring exactly one
     * batch per frame regardless of how many packets arrive.
     *
     * Uses a time budget instead of a fixed count so throughput scales with how
     * fast the client can actually process chunks (affected by render chunk pooling,
     * light engine optimizations, etc.).
     */
    fun drainDeferredBatch() {
        flushLoadedShipQueuedUpdates(Minecraft.getInstance().level)
        releaseDrawnHolds(Minecraft.getInstance().level)
        val size = deferredDispatch.size
        if (size == 0) return
        if (size > 1 && stalledChunks.awaitingReplacement) {
            deferredDispatch.prioritize(stalledChunks.destinationChunks())
        }
        dispatching = true
        inBulkDrain = true
        val perf = VSGameConfig.CLIENT.Performance
        val budget = when {
            size >= 200 -> perf.shipChunkPacketLargeBacklogBudgetMs.coerceIn(1, 500)
            size >= BACKLOG_FAST_PATH -> perf.shipChunkPacketBacklogBudgetMs.coerceIn(1, 300)
            else -> perf.shipChunkPacketBaseBudgetMs.coerceIn(1, 200)
        }
        val frameStart = System.nanoTime()
        val budgetNanos = budget * 1_000_000L
        var chunksProcessed = 0
        try {
            while (true) {
                val allowChunk = chunksProcessed == 0 || System.nanoTime() - frameStart < budgetNanos
                val update = deferredDispatch.poll(allowChunk) ?: break
                if (update is Update.Vanilla && update.packet is ClientboundLevelChunkWithLightPacket) chunksProcessed++
                dispatch(update)
            }
        } finally {
            dispatching = false
            inBulkDrain = false
            val totalMs = (System.nanoTime() - frameStart) / 1_000_000
            if (totalMs > 300L) {
                logger.info("[slow-drain] total={}ms chunks={} budget={}ms left={}",
                    totalMs, chunksProcessed, budget, deferredDispatch.size)
            }
            if (chunksProcessed >= 50) {
                val perChunkUs = (System.nanoTime() - frameStart) / chunksProcessed / 1000
                logger.debug("SeamlessChunksManager drain: {} chunks in {}ms ({}us/chunk, budget {}ms, queue left {})",
                    chunksProcessed, totalMs, perChunkUs, budget, deferredDispatch.size)
            }
        }
    }

    private fun dispatch(update: Update) = when (update) {
        is Update.Vanilla -> dispatch(update.packet)
        is Update.Custom -> update.action.run()
    }

    private fun dispatch(packet: Packet<*>) = when (packet) {
        is ClientboundBlockUpdatePacket -> listener.handleBlockUpdate(packet)
        is ClientboundSectionBlocksUpdatePacket -> listener.handleChunkBlocksUpdate(packet)
        is ClientboundLevelChunkWithLightPacket -> listener.handleLevelChunkWithLight(packet)
        else -> throw IllegalStateException("Didn't know how to dispatch packet: ${packet::class}")
    }

    private fun releaseDrawnHolds(level: ClientLevel?) {
        if (!stalledChunks.awaitingReplacement) return
        val retiring = mutableMapOf<ChunkPos, Map<Int, RetiringSection>>()
        stalledChunks.releaseReady(System.nanoTime(), { destinationState(level, it) }, { pos ->
            if (level != null && !level.isChunkInShipyard(pos.x, pos.z)) {
                val sections = retiringSections(level, pos)
                if (sections.isNotEmpty()) retiring[pos] = sections
            }
            releaseChunk(level, pos)
        }, System::nanoTime) { pos ->
            retiring[pos]?.any { (y, old) ->
                worldGeometry(pos, y) == old.geometry &&
                    (old.changed == null || ShipRenderViews.isVisibleWorldSource(old.changed))
            } == true
        }
    }

    private class RetiringSection(val geometry: Any, val changed: AABB?)

    private fun retiringSections(level: ClientLevel, pos: ChunkPos): Map<Int, RetiringSection> {
        val packets = queuedUpdates[pos] ?: return emptyMap()
        val changes = mutableMapOf<Int, AABBd>()
        fun include(block: BlockPos) {
            changes.getOrPut(block.y shr 4) { AABBd() }.union(block.x.toDouble(), block.y.toDouble(), block.z.toDouble())
        }
        var fullChunk = false
        for (update in packets) {
            if (update !is Update.Vanilla) continue
            when (val packet = update.packet) {
                is ClientboundBlockUpdatePacket -> include(packet.pos)
                is ClientboundSectionBlocksUpdatePacket -> packet.runUpdates { block, _ -> include(block) }
                is ClientboundLevelChunkWithLightPacket -> {
                    fullChunk = true
                    break
                }
            }
        }
        val sections = if (fullChunk) level.minSection until level.maxSection else changes.keys
        return buildMap {
            for (y in sections) {
                val geometry = worldGeometry(pos, y) ?: continue
                val changed = if (fullChunk) null else changes.getValue(y).toMinecraft().expandTowards(1.0, 1.0, 1.0)
                put(y, RetiringSection(geometry, changed))
            }
        }
    }

    private fun worldGeometry(pos: ChunkPos, y: Int): Any? {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) {
            return SodiumCompat.worldGeometry(pos.x, y, pos.z)
        }
        val renderer = Minecraft.getInstance().levelRenderer as? LevelRendererVanillaDuck
        return renderer?.`vs$worldGeometry`(pos.x, y, pos.z)
    }

    private fun destinationState(level: ClientLevel?, pos: ChunkPos): Destination {
        if (level == null) return Destination.READY
        val ship = level.getShipManagingPos(pos.x, pos.z) as? ClientShip ?: return Destination.MISSING
        val chunk = (level.chunkSource as? ClientChunkCacheDuck)?.`vs$getShipChunks`()?.get(pos.toLong())
        if (chunk == null || chunk.sections.all { it.hasOnlyAir() }) {
            val bounds = ship.shipAABB ?: return Destination.LOADING
            if (pos.maxBlockX < bounds.minX() || pos.minBlockX >= bounds.maxX() ||
                pos.maxBlockZ < bounds.minZ() || pos.minBlockZ >= bounds.maxZ()) return Destination.READY
            if (chunk != null) return if (deferredDispatch.hasPending(pos.toLong())) Destination.LOADING else Destination.EMPTY
            val player = Minecraft.getInstance().player ?: return Destination.LOADING
            val column = AABBd(
                pos.minBlockX.toDouble(), bounds.minY().toDouble(), pos.minBlockZ.toDouble(),
                pos.minBlockX + 16.0, bounds.maxY() + 1.0, pos.minBlockZ + 16.0
            ).transform(ship.shipToWorld)
            return if (column.signedDistanceTo(player.position().toJOML()) >= VSCoreConfig.SERVER.shipLoadDistance) {
                Destination.READY
            } else Destination.LOADING
        }
        return if (canReleaseOldBlocks(level, pos, ship, chunk)) Destination.READY else Destination.LOADING
    }

    // Other ship renderers have no readiness check, so for them the blocks' arrival counts
    private fun canReleaseOldBlocks(level: ClientLevel, pos: ChunkPos, ship: ClientShip, chunk: LevelChunk): Boolean {
        val sodium = ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM
        val terrain = ship.usesTerrainChunkRenderer ||
            (sodium && ship.usesBatchedRenderer && LoadedMods.iris && IrisCompat.isIrisShaderActive())
        if (!terrain && !ShipBatchRenderer.usesMesh(level, ship)) return true
        return chunk.sections.indices.all { i ->
            val y = chunk.getSectionYFromSectionIndex(i)
            chunk.sections[i].hasOnlyAir() || when {
                !terrain -> ShipBatchRenderer.INSTANCE.isSectionCompiled(ship.id, BlockPos(pos.x shl 4, y shl 4, pos.z shl 4))
                sodium -> SodiumCompat.isSectionReadyOrOutOfView(pos.x, y, pos.z)
                else -> Minecraft.getInstance().levelRenderer.let {
                    it.isChunkCompiled(BlockPos(pos.x shl 4, y shl 4, pos.z shl 4)) ||
                        (it as? LevelRendererVanillaDuck)?.`vs$isShipChunkVisible`(pos.x, y, pos.z) == false
                }
            }
        }
    }

    fun cleanup() {
        loadListener.unregister()
        unloadListener.unregister()
        onLevelChange()
        modelOffsets.clear()
        loadedShipClaims.clear()
    }

    /**
     * Attempt to defer a chunk update
     *
     * @return true if the chunk update was deferred, false if otherwise
     */
    fun queue(chunkX: Int, chunkZ: Int, packet: Packet<*>, level: ClientLevel): Boolean =
        queue(chunkX, chunkZ, level, packet) { Update.Vanilla(it, packet) }

    fun queueBlockAction(pos: BlockPos, level: ClientLevel, action: Supplier<Runnable>): Boolean =
        queue(pos.x shr 4, pos.z shr 4, level, null) { Update.Custom(it, action.get()) }

    private inline fun queue(
        chunkX: Int, chunkZ: Int, level: ClientLevel, packet: Packet<*>?, update: (Long) -> Update
    ): Boolean {
        // note, this will get re-called when we're processing the shipQueuedUpdates queue,
        // so if any updates in there are actually still stalled by a [PacketStopChunkUpdates] it will
        // be added to the queuedUpdates queue here (and vice versa)
        val chunkKey = ChunkPos.asLong(chunkX, chunkZ)
        val inShipyard = level.isChunkInShipyard(chunkX, chunkZ)

        // The chunk is in the shipyard, but we don't know what ship
        if (inShipyard &&
            level.getShipManagingPos(chunkX, chunkZ) == null
        ) {
            val claim = vsCore.newChunkClaimFromChunkPos(chunkX, chunkZ)
            if (isLoadedShipClaim(claim)) {
                // The ship-load event already happened; avoid stranding packets behind a one-shot callback.
                if (!dispatching && !stalledChunks.contains(chunkKey)) {
                    deferredDispatch.add(update(chunkKey))
                    return true
                }
            } else {
                logger.debug("Deferring ship update at <$chunkX, $chunkZ> for ${packet?.javaClass?.simpleName ?: "custom packet"}")
                shipQueuedUpdates
                    .computeIfAbsent(claim) { ConcurrentLinkedQueue() }
                    .add(update(chunkKey))

                return true
            }
        }

        // The chunk prevented from updating by a [PacketStopChunkUpdates]
        if (stalledChunks.contains(chunkKey)) {
            logger.debug("Deferring update at <$chunkX, $chunkZ> for ${packet?.javaClass?.simpleName ?: "custom packet"}")
            queuedUpdates
                .computeIfAbsent(ChunkPos(chunkX, chunkZ)) { ConcurrentLinkedQueue() }
                .add(update(chunkKey))

            return true
        }

        // Throttle shipyard chunk packets even when the ship is already loaded.
        // Without this, spawning 100 ships sends ~500 chunk packets that are all processed
        // in a single frame (each running toDenseVoxelUpdate with 4096 block lookups),
        // causing a massive client-side lag spike.
        // Skip this check when we're dispatching from the deferred queue (re-entrant call).
        if (!dispatching && inShipyard &&
            (packet is ClientboundLevelChunkWithLightPacket || deferredDispatch.hasPending(chunkKey))
        ) {
            deferredDispatch.add(update(chunkKey))
            return true
        }

        logger.trace("Received update at <$chunkX, $chunkZ> for ${packet?.javaClass?.simpleName ?: "custom packet"}")

        return false
    }
}
