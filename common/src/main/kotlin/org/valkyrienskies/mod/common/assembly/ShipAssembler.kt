package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.core.Vec3i
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.TicketType
import net.minecraft.world.Clearable
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.ServerLevelAccessor
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.ChunkStatus
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.phys.AABB
import net.minecraft.world.ticks.LevelChunkTicks
import net.minecraft.world.ticks.LevelTicks
import net.minecraft.world.ticks.ScheduledTick
import org.joml.Matrix4dc
import org.joml.Quaterniond
import org.joml.RoundingMode
import org.joml.Vector2i
import org.joml.Vector3d
import org.joml.Vector3i
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.mod.common.assembly.ShipAssembler.assembleToShipFull
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.debug.ShipDebugService
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.entity.handling.VSEntityManager
import org.valkyrienskies.mod.common.entity.handling.WorldEntityHandler
import org.valkyrienskies.mod.common.executeIf
import org.valkyrienskies.mod.common.fluid.FractionalFluidLifecycle
import org.valkyrienskies.mod.common.forEach
import org.valkyrienskies.mod.common.getLoadedShipManagingPos
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.inAssemblyBlacklist
import org.valkyrienskies.mod.common.isChunkLoadedForVS
import org.valkyrienskies.mod.common.networking.sendRestartChunkUpdates
import org.valkyrienskies.mod.common.networking.sendStopChunkUpdates
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.toDenseVoxelUpdate
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils
import org.valkyrienskies.mod.common.util.splitSettings
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toJOMLD
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.common.world.VSTicketType
import org.valkyrienskies.mod.common.yRange
import org.valkyrienskies.mod.mixin.accessors.server.level.ServerChunkCacheAccessor
import org.valkyrienskies.mod.util.StructureTemplateFillFromVoxelSet
import org.valkyrienskies.mod.util.logger
import org.valkyrienskies.mod.util.updateBlock
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.locks.LockSupport

object ShipAssembler {

    val ASSEMBLY_LOGGER = logger("(Valkyrien Skies) Sandwich Factory").logger

    class SingleItemMap<K, V>(val mkey: K, val mvalue: V, val default: V, val defaultFn: ((K) -> V)? = null): Map<K, V> {
        override val size: Int = 1
        override val keys: Set<K> = setOf(mkey)

        override val values: Collection<V> = setOf(mvalue)
        override val entries: Set<Map.Entry<K, V>> = setOf(object : Map.Entry<K, V> {
            override val key = mkey
            override val value = mvalue
        })

        override fun isEmpty(): Boolean = false
        override fun containsKey(key: K): Boolean = true
        override fun containsValue(value: V): Boolean = true
        override fun get(key: K): V? = if (key == this.mkey) mvalue else defaultFn?.invoke(key) ?: default
    }

    @JvmStatic
    fun findMinAndMax(blocks: Iterable<BlockPos>): Pair<BlockPos, BlockPos> {
        val minCorner = BlockPos.MutableBlockPos(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        val maxCorner = BlockPos.MutableBlockPos(Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)

        for (pos in blocks) {
            minCorner.x = Math.min(minCorner.x, pos.x)
            minCorner.y = Math.min(minCorner.y, pos.y)
            minCorner.z = Math.min(minCorner.z, pos.z)

            maxCorner.x = Math.max(maxCorner.x, pos.x)
            maxCorner.y = Math.max(maxCorner.y, pos.y)
            maxCorner.z = Math.max(maxCorner.z, pos.z)
        }

        return minCorner to maxCorner
    }

    private fun destinationCorner(center: Vector3i, offset: Vector3d): BlockPos =
        Vector3d(center).sub(offset).ceil().let { BlockPos(it.x.toInt(), it.y.toInt(), it.z.toInt()) }

    internal fun chunksForMove(
        blocks: Set<BlockPos>, sourceCorner: BlockPos, destinationCorner: BlockPos
    ): Pair<Set<ChunkPos>, Set<ChunkPos>> {
        val sourceChunks = linkedSetOf<ChunkPos>()
        val destinationChunks = linkedSetOf<ChunkPos>()
        val dx = destinationCorner.x - sourceCorner.x
        val dz = destinationCorner.z - sourceCorner.z
        for (pos in blocks) {
            sourceChunks.add(ChunkPos(pos))
            destinationChunks.add(ChunkPos((pos.x + dx) shr 4, (pos.z + dz) shr 4))
        }
        return sourceChunks to destinationChunks
    }

    // Placement updates each edge block's outside neighbours, which lie in the next chunk when the edge is on a border
    // These chunks are loaded anyways, this groups them to save single-chunk-load slowdowns
    private fun edgeNeighbourChunks(
        blocks: Set<BlockPos>, sourceCorner: BlockPos, destinationCorner: BlockPos
    ): Set<ChunkPos> {
        val chunks = linkedSetOf<ChunkPos>()
        val dx = destinationCorner.x - sourceCorner.x
        val dz = destinationCorner.z - sourceCorner.z
        for (pos in blocks) {
            val x = pos.x + dx
            val z = pos.z + dz
            if (x and 15 == 0) chunks.add(ChunkPos((x - 1) shr 4, z shr 4))
            if (x and 15 == 15) chunks.add(ChunkPos((x + 1) shr 4, z shr 4))
            if (z and 15 == 0) chunks.add(ChunkPos(x shr 4, (z - 1) shr 4))
            if (z and 15 == 15) chunks.add(ChunkPos(x shr 4, (z + 1) shr 4))
        }
        return chunks
    }

    // The new ship gets one split check after placement instead of a request per placed block
    private fun placeWithOneSplitRequest(level: ServerLevel, toShip: ServerShip?, place: Runnable) {
        val newShip = toShip?.activeChunksSet?.size == 0
        ValkyrienSkiesMod.splitHandler.withoutQueuingSplits(level, setOfNotNull(toShip?.id), place)
        if (toShip != null && VSCoreConfig.SERVER.sp.enableSplitting) {
            ValkyrienSkiesMod.splitHandler.queueSplit(level, toShip.id, if (newShip) toShip.shipAABB else null)
        }
    }

    private val DIRECTIONS = Direction.values()

    // Only faces whose neighbour changed in the move are updated
    private fun updateShapeAtNewNeighbours(
        level: ServerLevel, sources: Set<BlockPos>, changedSources: Set<BlockPos>,
        source: BlockPos, dest: BlockPos, state: BlockState
    ): BlockState {
        var shaped = state
        for (direction in DIRECTIONS) {
            val neighbourSource = source.relative(direction)
            if (neighbourSource in sources && neighbourSource !in changedSources) continue
            val neighbourDest = dest.relative(direction)
            shaped = shaped.updateShape(direction, level.getBlockState(neighbourDest), level, dest, neighbourDest)
        }
        return shaped
    }

    private fun settleMovedBlocks(level: ServerLevel, sources: Set<BlockPos>, offset: BlockPos, drop: Boolean) {
        val toCheck = ArrayDeque(sources)
        val changedSources = HashSet<BlockPos>()
        // Chained updates stop at the server's limit as vanilla's do
        val maxRechecks = level.server.maxChainedNeighborUpdates
        var rechecks = 0
        while (toCheck.isNotEmpty()) {
            val source = toCheck.removeFirst()
            val dest = source.offset(offset)
            val state = level.getBlockState(dest)
            if (state.isAir) continue
            val shaped = updateShapeAtNewNeighbours(level, sources, changedSources, source, dest, state)
            if (shaped === state) continue
            changedSources.add(source)
            if (shaped.isAir) {
                if (drop) {
                    Block.dropResources(state, level, source, level.getBlockEntity(dest))
                    level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, source, Block.getId(state))
                }
                // As a move, so rails and redstone leave their neighbours to the updates below
                level.setBlock(dest, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_MOVE_BY_PISTON)
            } else {
                level.setBlock(dest, shaped, Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE)
            }
            for (direction in DIRECTIONS) {
                val neighbour = source.relative(direction)
                if (neighbour !in sources) continue
                if (maxRechecks < 0 || rechecks < maxRechecks) {
                    toCheck.addLast(neighbour)
                } else if (rechecks == maxRechecks) {
                    val skipped = neighbour.offset(offset).toShortString()
                    ASSEMBLY_LOGGER.error(
                        "Too many chained neighbor updates. Skipping the rest. First skipped position: $skipped"
                    )
                }
                rechecks++
            }
        }
        for (source in sources) {
            val dest = source.offset(offset)
            val state = level.getBlockState(dest)
            // Updates the shape of each unmoved block touching a moved block, breaking it with drops if unsupported.
            // Moved blocks are skipped, as the loop above already updated them.
            var hasMovedNeighbour = false
            for (direction in DIRECTIONS) {
                if (source.relative(direction) in sources) { hasMovedNeighbour = true; continue }
                val outside = dest.relative(direction)
                val outsideState = level.getBlockState(outside)
                if (outsideState.isAir) continue
                val updated = outsideState.updateShape(direction.opposite, state, level, outside, dest)
                if (updated !== outsideState) Block.updateOrDestroy(outsideState, updated, level, outside, Block.UPDATE_CLIENTS)
            }
            level.blockUpdated(dest, state.block)
            // blockUpdated notifies only neighbours, so a block with no moved neighbour is notified here.
            // Rails, wire, and repeaters check support only when notified. Torches and signs and such check it in updateShape.
            if (drop && !hasMovedNeighbour && !state.isAir) level.neighborChanged(dest, state.block, dest)
        }
    }

    private fun restartChunkUpdates(level: ServerLevel, chunks: List<Vector2i>, discarded: Set<ChunkPos>) {
        val (empty, remaining) = if (discarded.isEmpty()) emptyList<Vector2i>() to chunks
            else chunks.partition { ChunkPos(it.x, it.y) in discarded }
        level.players().forEach { player ->
            with(vsCore.simplePacketNetworking) {
                if (empty.isNotEmpty()) sendRestartChunkUpdates(empty, player.playerWrapper)
                if (remaining.isNotEmpty()) sendRestartChunkUpdates(remaining, player.playerWrapper)
            }
        }
    }

    private fun discardShip(level: ServerLevel, ship: ServerShip, chunks: Set<ChunkPos>) {
        level.shipObjectWorld.deleteShip(ship)
        for (cp in chunks) level.chunkSource.removeRegionTicket(VSTicketType.SHIP_CHUNK, cp, 0, cp)
    }

    // Waiting for the whole chunk pipeline is slow per wait. We skip this by waiting in parallel.
    private fun requestChunks(level: ServerLevel, chunks: Collection<ChunkPos>) {
        val chunkSource = level.chunkSource
        for (cp in chunks) chunkSource.addRegionTicket(TicketType.UNKNOWN, cp, 0, cp)
        // We run this ourselves as to start loading chunks now
        (chunkSource as ServerChunkCacheAccessor).callRunDistanceManagerUpdates()
    }

    private fun copyScheduledTicks(level: ServerLevel, blocks: Set<BlockPos>, offset: BlockPos) {
        for (chunkPos in blocks.mapTo(HashSet()) { ChunkPos(it) }) {
            val chunk = level.getChunk(chunkPos.x, chunkPos.z)
            (chunk.blockTicks as? LevelChunkTicks<Block>)?.let {
                copyTicks(level, it, level.blockTicks, blocks, offset)
            }
            (chunk.fluidTicks as? LevelChunkTicks<Fluid>)?.let {
                copyTicks(level, it, level.fluidTicks, blocks, offset)
            }
        }
    }

    private fun <BlockOrFluid> copyTicks(
        level: ServerLevel, from: LevelChunkTicks<BlockOrFluid>, to: LevelTicks<BlockOrFluid>,
        blocks: Set<BlockPos>, offset: BlockPos
    ) {
        for (tick in from.all.filter { it.pos() in blocks }.toList()) {
            val pos = tick.pos().offset(offset)
            to.schedule(ScheduledTick(tick.type(), pos, tick.triggerTick(), tick.priority(), level.nextSubTickCount()))
        }
    }

    data class AssembleContext(val ship: ServerShip, val fromCenter: Vector3d, val toCenter: Vector3d)

    private fun splitVelocity(fromShip: ServerShip?, fromCenter: Vector3d, posOffset: Vector3d): Vector3d {
        if (fromShip == null) return Vector3d()
        val newWorldCom = fromShip.shipToWorld.transformPosition(Vector3d(fromCenter)).add(posOffset)
        val parentCom = fromShip.shipToWorld.transformPosition(Vector3d(fromShip.inertiaData.centerOfMass))
        val r = newWorldCom.sub(parentCom)
        return Vector3d(fromShip.velocity).add(Vector3d(fromShip.angularVelocity).cross(r))
    }

    internal fun dominantPiece(pieces: List<ShipPhysicalPiece>, blocks: Iterable<BlockPos>): ShipPhysicalPiece? {
        if (pieces.isEmpty()) return null
        val counts = IntArray(pieces.size)
        val world = Vector3d()
        val cell = Vector3i()
        for (pos in blocks) {
            for ((i, piece) in pieces.withIndex()) {
                piece.shipToWorld.transformPosition(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, world)
                if (piece.blockPositionAt(world, cell) != null) counts[i]++
            }
        }
        val best = counts.indices.maxByOrNull { counts[it] } ?: return null
        return if (counts[best] > 0) pieces[best] else null
    }

    @JvmStatic
    fun assembleToShipFull(level: ServerLevel, blocks: Set<BlockPos>, scale: Double = 1.0): AssembleContext =
        assembleToShipFull(level, blocks, scale, false)

    @JvmStatic
    @OptIn(GameTickOnly::class)
    fun assembleToShipFull(
        level: ServerLevel, blocks: Set<BlockPos>, scale: Double, useVSBlacklist: Boolean
    ): AssembleContext {
        if (blocks.isEmpty()) {
            val error = AssemblyException("Assembly function received an empty set of blocks")
            ASSEMBLY_LOGGER.error(error)
            throw error
        }

        val (minB, maxB) = findMinAndMax(blocks)
        val oldMin = minB.toJOMLD()
        val oldMax = maxB.toJOMLD()
        //offset to center from corner of structure
        val offset = oldMax.get(Vector3d())
            .sub(oldMin)
            .add(1.0, 1.0, 1.0)
            .div(2.0)
        val fromCenter = offset.get(Vector3d()).add(oldMin)

        val fromShip = level.getLoadedShipManagingPos(fromCenter) ?: level.getShipManagingPos(fromCenter)
        val oldScale = fromShip?.transform?.scaling?.x() ?: 1.0
        val piece = fromShip?.let { dominantPiece(level.allShips.getSplitPieces(it.id), blocks) }
        val sourceToWorld: Matrix4dc? = piece?.shipToWorld ?: fromShip?.shipToWorld
        val image = if (piece == null || fromShip == null) Quaterniond() else
            piece.shipToWorld.getNormalizedRotation(Quaterniond())
                .mul(Quaterniond(fromShip.transform.shipToWorldRotation).conjugate()).normalize()
        val worldOldCenter = sourceToWorld?.transformPosition(fromCenter.get(Vector3d())) ?: fromCenter.get(Vector3d())

        val toShip = level.shipObjectWorld.createNewShipAtBlock(Vector3i(worldOldCenter, RoundingMode.FLOOR), false, scale * oldScale, level.dimensionId)
        toShip.isStatic = fromShip == null || fromShip.isStatic
        ShipDebugService.markCreated(level.server, toShip, fromShip)

        // Mark as recently spawned immediately so player movement packets processed
        // during chunk loading don't treat this new ship as "unloaded".
        EntityShipCollisionUtils.markShipAsRecentlySpawned(
            toShip.id, level.server.tickCount.toLong()
        )

        val claimCenter = toShip.chunkClaim.getCenterBlockCoordinates(level.yRange, Vector3i())
        val destination = destinationCorner(claimCenter, offset)
        (toShip as VsiServerShip).setAttachmentBeforeLoad(ShipModelOffset.forMove(fromShip, minB, destination))
        val rotation = fromShip?.transform?.shipToWorldRotation?.let { Quaterniond(image).mul(it) } ?: Quaterniond()
        val scaling = Vector3d(scale * oldScale, scale * oldScale, scale * oldScale)
        // Sets the new ship's pose to where the blocks stand now, before they are moved into the shipyard.
        // Items dropped in the new ship's shipyard during the move, like from blocks losing support, then appear in the world where their blocks stood.
        toShip.unsafeSetKinematics(vsCore.newBodyKinematics(Vector3d(), Vector3d(), vsCore.newBodyTransform(
            worldOldCenter, rotation, scaling, destination.toJOMLD().add(offset)
        )))

        val (wasSuccessful, _, toCenter) = ValkyrienSkiesMod.platformUtils.withoutBlockSnapshots(level) {
            moveBlocksFromTo(level, blocks, fromShip, toShip, minB, maxB, claimCenter, true, useVSBlacklist)
        }

        if (!wasSuccessful) {
            level.shipObjectWorld.deleteShip(toShip)
            val error = AssemblyException("Every block to assemble is air or blacklisted")
            ASSEMBLY_LOGGER.error(error)
            throw error
        }

        //teleport fn uses COM as center of ship, so it calculates such offset that centerOfShip will be "center" instead
        val comOffset = Vector3d(toShip.inertiaData.centerOfMass).sub(Vector3d(toCenter))
        val posOffset = fromShip?.shipToWorld?.transformDirection(Vector3d(comOffset)) ?: comOffset
        val imagePosOffset = sourceToWorld?.transformDirection(Vector3d(comOffset)) ?: comOffset

        toShip.unsafeSetKinematics(vsCore.newBodyKinematics(
            image.transform(splitVelocity(fromShip, fromCenter, posOffset)),
            image.transform(Vector3d(fromShip?.angularVelocity ?: Vector3d())),
            vsCore.newBodyTransform(
                (sourceToWorld?.transformPosition(Vector3d(fromCenter)) ?: Vector3d(fromCenter)).add(imagePosOffset),
                rotation,
                scaling,
                // The position is the centre of mass in the world, so the origin must be too until physics takes over
                Vector3d(toShip.inertiaData.centerOfMass)
            )
        ))
        toShip.isStatic = false
        if (fromShip != null && !fromShip.isStatic && piece == null && scale == 1.0) {
            toShip.setSplitSource(fromShip.id, fromCenter.sub(toCenter, Vector3d()))
        }

        return AssembleContext(toShip, fromCenter, toCenter)
    }

    @OptIn(GameTickOnly::class)
    internal fun transferRetainedWater(level: ServerLevel, fromShip: ServerShip?, toShip: ServerShip?,
                                      blocks: Set<BlockPos>, sourceCorner: BlockPos, destinationCorner: BlockPos) {
        // World source blocks carry their own liquid state through the ordinary block move.
        val source = fromShip ?: return
        val world = level.shipObjectWorld
        val target = toShip?.id ?: checkNotNull(world.dimensionToGroundBodyIdImmutable[level.dimensionId])
        val coordinates = IntArray(Math.multiplyExact(blocks.size, 3))
        var index = 0
        for (block in blocks) {
            coordinates[index++] = block.x; coordinates[index++] = block.y; coordinates[index++] = block.z
        }
        world.moveFluidWithBlocks(source.id, target, level.dimensionId, coordinates,
            Vector3i(Math.subtractExact(destinationCorner.x, sourceCorner.x),
                Math.subtractExact(destinationCorner.y, sourceCorner.y),
                Math.subtractExact(destinationCorner.z, sourceCorner.z)))
    }

    // Call before removing the source blocks, or Create controllers will disassemble their contraptions
    private fun discardCapturedEntities(template: StructureTemplateFillFromVoxelSet): Map<Player, UUID> {
        val playerVehicles = template.`vs$getCapturedEntities`().flatMap { it.indirectPassengers }
            .filterIsInstance<Player>().associateWith { it.vehicle!!.uuid }
        for (entity in template.`vs$getCapturedEntities`()) {
            for (passenger in entity.indirectPassengers) {
                if (passenger !is Player && passenger.type.canSerialize()) {
                    Clearable.tryClear(passenger)
                    passenger.discard()
                }
            }
            // Its copy holds the contents, which discarding would drop
            Clearable.tryClear(entity)
            entity.discard()
        }
        return playerVehicles
    }

    private fun remountPlayers(template: StructureTemplateFillFromVoxelSet, playerVehicles: Map<Player, UUID>) {
        // The level cannot find these by UUID until their chunks are visible
        val placed = template.`vs$takePlacedVehicles`().flatMap { listOf(it) + it.indirectPassengers }.associateBy { it.uuid }
        for ((player, vehicle) in playerVehicles) {
            placed[vehicle]?.let { player.startRiding(it, true) }
        }
    }

    // Conservative: the template path applies the exact ownership check, the fast path moves no entities
    private fun mayOwnEntities(level: Level, min: BlockPos, max: BlockPos): Boolean {
        val bounds = AABB(
            min.x.toDouble(), min.y.toDouble(), min.z.toDouble(),
            max.x + 1.0, max.y + 1.0, max.z + 1.0
        ).inflate(1.0)
        return level.getEntitiesOfClass(Entity::class.java, bounds) {
            !it.isPassenger && VSEntityManager.getHandler(it) != WorldEntityHandler
        }.isNotEmpty()
    }

    data class MoveContext(val wasSuccessful: Boolean, val fromCenter: Vector3d, val toCenter: Vector3d)
    private val failedMove = MoveContext(false, Vector3d(), Vector3d())

    @JvmStatic
    fun moveBlocksFromTo(
        level: ServerLevel,
        blocks: Set<BlockPos>,
        fromShip: ServerShip?, toShip: ServerShip?,
        minStructurePos: BlockPos, maxStructurePos: BlockPos,
        toCenter: Vector3i,
        removeOriginal: Boolean = true)
    : MoveContext =
        moveBlocksFromTo(
            level, blocks, fromShip, toShip, minStructurePos, maxStructurePos, toCenter, removeOriginal, false
        )

    @JvmStatic
    @OptIn(GameTickOnly::class)
    fun moveBlocksFromTo(
        level: ServerLevel,
        blocks: Set<BlockPos>,
        fromShip: ServerShip?, toShip: ServerShip?,
        minStructurePos: BlockPos, maxStructurePos: BlockPos,
        toCenter: Vector3i,
        removeOriginal: Boolean,
        useVSBlacklist: Boolean)
    : MoveContext {
        val blocks = blocks.filter {
            level.getBlockState(it).let { state -> !state.isAir && (!useVSBlacklist || !state.inAssemblyBlacklist()) }
        }.toSet()
        if (blocks.isEmpty()) return failedMove

        val fromId = fromShip?.id ?: -1L
        val eventData = mutableMapOf<String, CompoundTag>()

        val oldMin = minStructurePos.toJOMLD()
        val oldMax = maxStructurePos.toJOMLD()
        //offset to center from corner of structure
        val offset = oldMax.get(Vector3d())
            .sub(oldMin)
            .add(1.0, 1.0, 1.0)
            .div(2.0)
        val fromCenter = offset.get(Vector3d()).add(oldMin)

        val cornerOfShip = destinationCorner(toCenter, offset)
        val (sourceChunks, destChunks) = chunksForMove(blocks, minStructurePos, cornerOfShip)
        // waiting only at placement lets queued light work finish while the old blocks are removed
        val placementChunks = destChunks + edgeNeighbourChunks(blocks, minStructurePos, cornerOfShip)
        requestChunks(level, placementChunks)
        val splitHold = (fromShip as? LoadedServerShip)?.splitSettings()?.hold()
        try {
            FractionalFluidLifecycle.beginMove(level, blocks, fromShip, toShip, minStructurePos, cornerOfShip, !removeOriginal).use { fluidTransfer ->
                // ========== Copy Blocks
                VSAssemblyEvents.beforeCopy.emit(VSAssemblyEvents.BeforeCopy(level, oldMin, oldMax, fromCenter, fromShip, blocks, eventData))

                val template = StructureTemplate()
                template as StructureTemplateFillFromVoxelSet
                template.`vs$fillFromVoxelSet`(
                    level, blocks,
                    fromShip, fromShip?.let { listOf(it) } ?: emptyList(),
                    SingleItemMap(fromId, fromCenter, Vector3d()),
                    minStructurePos, maxStructurePos,
                    if (removeOriginal) blocks else null
                )

                // ========== Pause Chunk Updates

                val chunkPoses = sourceChunks + destChunks
                val chunkPosesJOML = chunkPoses.map { it.toJOML() }

                level.players().forEach { player ->
                    ASSEMBLY_LOGGER.debug("Pausing chunk updates for ${player.name}")
                    with(vsCore.simplePacketNetworking) {
                        sendStopChunkUpdates(chunkPosesJOML, player.playerWrapper)
                    }
                }

                // ========== Removing Old Blocks
                val playerVehicles = if (removeOriginal) discardCapturedEntities(template) else emptyMap()
                if (removeOriginal) {
                    // All emptied first, so a block broken by a neighbour's removal spills nothing
                    for (pos in blocks) {
                        level.getBlockEntity(pos)?.let {
                            if (it is Clearable) {
                                Clearable.tryClear(it)
                            } else {
                                MovedBlockEntityTags.clearBeforeRemoval(it)
                            }
                            // Without this, copycats still drop their items
                            level.removeBlockEntity(pos)
                        }
                    }
                    AssemblyDropBlocker.withoutDropsAt(level, blocks) {
                        for (pos in blocks) {
                            val state = level.getBlockState(pos)
                            level.setBlock(pos, Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE)
                            // The flag also skips redstone wire's diagonal updates
                            state.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS, 511)
                        }
                    }
                    for (pos in blocks) {
                        level.removeBlock(pos, false)
                    }
                }
                // ========== Placing New Blocks

                //structure template builds from a corner, so offset center of plot so that structure's center and center of
                //plot roughly align
                val centerOfShip = cornerOfShip.toJOMLD().add(offset)

                val structureSettings = StructurePlaceSettings().addProcessor(
                    ICopyableProcessor(
                        SingleItemMap(fromId, toShip?.id ?: -1L, -1L) {it},
                        SingleItemMap(fromId, Pair(fromCenter, Vector3d(centerOfShip)), Pair(Vector3d(), Vector3d())),
                        cornerOfShip.subtract(minStructurePos)
                    )
                )

                structureSettings.rotationPivot = cornerOfShip
                // Skips StructureTemplate's last pass, which removes unsupported blocks without drops. settleMovedBlocks then drops them as appropriate
                structureSettings.knownShape = true
                val blockOffset = cornerOfShip.subtract(minStructurePos)

                // preload target chunks in batch to skip slow single chunk loads
                for (cp in placementChunks) level.getChunk(cp.x, cp.z)
                VSAssemblyEvents.onPasteBeforeBlocksAreLoaded.emit(VSAssemblyEvents.OnPasteBeforeBlocksAreLoaded(level, fromShip, toShip, Pair(fromCenter, centerOfShip), eventData))
                val toShipWasEmpty = toShip != null && toShip.shipAABB == null
                var anyBlockLeft = false
                copyScheduledTicks(level, blocks, blockOffset)
                placeWithOneSplitRequest(level, toShip) {
                    val placeFlags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE
                    if (template.placeInWorld(level, cornerOfShip, cornerOfShip, structureSettings, level.random, placeFlags)) {
                        fluidTransfer?.complete()
                    }
                    settleMovedBlocks(level, blocks, blockOffset, removeOriginal)
                    anyBlockLeft = blocks.any { !level.getBlockState(it.offset(blockOffset)).isAir }
                }
                remountPlayers(template, playerVehicles)

                if (removeOriginal) {
                    transferRetainedWater(level, fromShip, toShip, blocks, minStructurePos, cornerOfShip)
                    StructureMetadataRelocator.relocateStructureMetadata(level, blocks, minStructurePos, maxStructurePos, cornerOfShip)
                }

                // Compute correct sky light for the destination blocks using column-based shadows.
                val moveDestPositions = blocks.map { srcPos ->
                    val dx = srcPos.x - minStructurePos.x
                    val dy = srcPos.y - minStructurePos.y
                    val dz = srcPos.z - minStructurePos.z
                    BlockPos(cornerOfShip.x + dx, cornerOfShip.y + dy, cornerOfShip.z + dz)
                }
                initSkyLightForShip(level, moveDestPositions)

                // ========== Resume Chunk Updates
                val timeAtExecution = level.server.tickCount
                // Clients hold the old blocks until the ship is drawn, so resuming only has to follow a tick's block broadcast
                val discard = toShipWasEmpty && !anyBlockLeft
                level.server.executeIf({ level.server.tickCount > timeAtExecution }) {
                    restartChunkUpdates(level, chunkPosesJOML, if (discard) destChunks else emptySet())
                }
                level.server.executeIf(
                    // This condition will return true if all modified chunks have been both loaded
                    { chunkPoses.all(level::isChunkLoadedForVS) || level.server.tickCount - timeAtExecution > 20 }
                ) {
                    splitHold.use {
                        if (level.server.tickCount - timeAtExecution > 20) {
                            ASSEMBLY_LOGGER.warn("Timed out waiting for chunks to start ticking after assembly! Forcibly resuming...")
                            ASSEMBLY_LOGGER.warn("All chunks involved in assembly: $chunkPoses")
                            ASSEMBLY_LOGGER.warn("Chunks that were not loaded: ${chunkPoses.filterNot { level.isChunkLoadedForVS(it) }}")
                        }
                        VSAssemblyEvents.onPasteAfterBlocksAreLoaded.emit(VSAssemblyEvents.OnPasteAfterBlocksAreLoaded(level, fromShip, toShip, Pair(fromCenter, centerOfShip), eventData))
                        //force update connectivity because this new assemblyslop doesn't update it :(
                        if (VSCoreConfig.SERVER.sp.enableConnectivity) {
                            for (pos in chunkPoses) {
                                val worldChunk = level.getChunk(pos.x, pos.z) ?: continue
                                val chunkSections = worldChunk.sections ?: continue
                                for (sectionY in 0 until worldChunk.sectionsCount) {
                                    val sectionPos = Vector3i(pos.x, worldChunk.getSectionYFromSectionIndex(sectionY), pos.z)
                                    val section = chunkSections[sectionY] ?: continue
                                    if (section.hasOnlyAir()) continue
                                    val update = section.toDenseVoxelUpdate(sectionPos, level)
                                    level.shipObjectWorld.forceUpdateConnectivityChunk(
                                        level.dimensionId,
                                        sectionPos.x,
                                        sectionPos.y,
                                        sectionPos.z,
                                        update
                                    )
                                }
                            }
                        }
                    }

                    if (discard && level.shipObjectWorld.allShips.getById(toShip!!.id) != null) {
                        level.shipObjectWorld.deleteShip(toShip)
                    }
                }

                return MoveContext(true, fromCenter, centerOfShip)
            }
        } catch (error: Throwable) {
            splitHold?.close()
            throw error
        }
    }

    @JvmStatic
    @OptIn(GameTickOnly::class)
    fun assembleToShip(level: ServerLevel, blocks: Set<BlockPos>, scale: Double = 1.0): ServerShip {
        return assembleToShipFull(level, blocks, scale).ship
    }

    @JvmStatic
    fun assembleToShip(level: ServerLevel, blocks: Set<BlockPos>, scale: Double, useVSBlacklist: Boolean): ServerShip {
        return assembleToShipFull(level, blocks, scale, useVSBlacklist).ship
    }
    //legacy method to not break shit
    @Deprecated("Old")
    fun assembleToShip(level: Level, blocks: List<BlockPos>, removeOriginal: Boolean, scale: Double = 1.0, shouldDisableSplitting: Boolean = false): ServerShip {
        return assembleToShip(level as ServerLevel, blocks.toSet(), scale)
    }

    /**
     * Batch-assembles multiple independent block sets into separate ships.
     * This is much faster than calling [assembleToShipFull] in a loop because it:
     * 1. Sends a single PacketStopChunkUpdates/PacketRestartChunkUpdates for all ships
     * 2. Batches all connectivity updates into one pass
     * 3. Uses a single executeIf callback instead of one per ship
     *
     * Each entry in [blockSets] is assembled into its own ship. Returns a list of [AssembleContext].
     */
    @JvmStatic
    fun batchAssembleToShips(
        level: ServerLevel, blockSets: List<Set<BlockPos>>, scale: Double = 1.0
    ): List<AssembleContext> = batchAssembleToShips(level, blockSets, scale, false)

    @JvmStatic
    @OptIn(GameTickOnly::class)
    fun batchAssembleToShips(
        level: ServerLevel, blockSets: List<Set<BlockPos>>, scale: Double, useVSBlacklist: Boolean
    ): List<AssembleContext> {
        if (blockSets.isEmpty()) return emptyList()

        val results = mutableListOf<AssembleContext>()
        val allDestChunkPoses = linkedSetOf<ChunkPos>()
        val allSourceChunkPoses = linkedSetOf<ChunkPos>()
        val allEdgeChunkPoses = linkedSetOf<ChunkPos>()

        // Phase 1: Create all ships and compute chunk positions (no packets sent yet)
        data class PendingAssembly(
            val blocks: Set<BlockPos>,
            val fromShip: ServerShip?,
            val toShip: ServerShip,
            val minB: BlockPos,
            val maxB: BlockPos,
            val fromCenter: Vector3d,
            val destinationCorner: BlockPos,
            val offset: Vector3d,
            val destChunks: Set<ChunkPos>
        )

        val pendingAssemblies = mutableListOf<PendingAssembly>()

        val phase1Start = System.currentTimeMillis()
        for (blockSet in blockSets) {
            if (blockSet.isEmpty()) continue

            val (minB, maxB) = findMinAndMax(blockSet)
            val oldMin = minB.toJOMLD()
            val oldMax = maxB.toJOMLD()
            val offset = oldMax.get(Vector3d()).sub(oldMin).add(1.0, 1.0, 1.0).div(2.0)
            val fromCenter = offset.get(Vector3d()).add(oldMin)

            val fromShip = level.getLoadedShipManagingPos(fromCenter) ?: level.getShipManagingPos(fromCenter)
            val oldScale = fromShip?.transform?.scaling?.x() ?: 1.0
            val worldOldCenter = fromShip?.shipToWorld?.transformPosition(fromCenter.get(Vector3d())) ?: fromCenter.get(Vector3d())

            val toShip = level.shipObjectWorld.createNewShipAtBlock(
                Vector3i(worldOldCenter, RoundingMode.FLOOR), false, scale * oldScale, level.dimensionId
            )
            toShip.isStatic = fromShip == null || fromShip.isStatic
            ShipDebugService.markCreated(level.server, toShip, fromShip)

            // Mark ship as recently spawned immediately so that player movement packets
            // processed during managedBlock (in the preload phase) don't treat this new
            // ship as "unloaded" and freeze the player.
            EntityShipCollisionUtils.markShipAsRecentlySpawned(
                toShip.id, level.server.tickCount.toLong()
            )

            val toCenter = toShip.chunkClaim.getCenterBlockCoordinates(level.yRange, Vector3i())
            val destinationCorner = destinationCorner(toCenter, offset)
            (toShip as VsiServerShip).setAttachmentBeforeLoad(ShipModelOffset.forMove(fromShip, minB, destinationCorner))
            val (sourceChunks, destChunks) = chunksForMove(blockSet, minB, destinationCorner)

            allSourceChunkPoses.addAll(sourceChunks)
            allDestChunkPoses.addAll(destChunks)
            allEdgeChunkPoses.addAll(edgeNeighbourChunks(blockSet, minB, destinationCorner))

            pendingAssemblies.add(PendingAssembly(
                blockSet, fromShip, toShip, minB, maxB, fromCenter, destinationCorner, offset, destChunks
            ))
        }

        val phase1Ms = System.currentTimeMillis() - phase1Start
        if (pendingAssemblies.size > 5) {
            ASSEMBLY_LOGGER.info("Batch assembly phase 1 (create ${pendingAssemblies.size} ships): ${phase1Ms}ms (${phase1Ms / pendingAssemblies.size}ms/ship)")
        }

        if (pendingAssemblies.isEmpty()) return emptyList()

        // Phase 2: Send ONE batch PacketStopChunkUpdates for ALL ships
        val allChunkPoses = allSourceChunkPoses + allDestChunkPoses // already deduplicated (sets)
        val allChunkPosesJOML = allChunkPoses.map { it.toJOML() }
        level.players().forEach { player ->
            with(vsCore.simplePacketNetworking) {
                sendStopChunkUpdates(allChunkPosesJOML, player.playerWrapper)
            }
        }

        // Pre-load all destination and edge-neighbour chunks.
        val preloadStart = System.currentTimeMillis()
        val chunkSource = level.chunkSource

        val preloadChunks = allDestChunkPoses + allEdgeChunkPoses
        BatchAssemblyFastPath.registerAll(preloadChunks)
        try {
            for (cp in allDestChunkPoses) {
                chunkSource.addRegionTicket(
                    VSTicketType.SHIP_CHUNK, cp, 0, cp
                )
            }
            // UNKNOWN tickets expire on their own, so neighbour chunks are not kept ticking like ship chunks
            requestChunks(level, allEdgeChunkPoses)

            val chunkSourceAccessor = chunkSource as
                ServerChunkCacheAccessor
            chunkSourceAccessor.callRunDistanceManagerUpdates()

            val preloadFutures = preloadChunks.map { cp ->
                chunkSourceAccessor.callGetChunkFutureMainThread(
                    cp.x, cp.z, ChunkStatus.FULL, false
                )
            }

            val allChunksLoaded =
                CompletableFuture.allOf(*preloadFutures.toTypedArray())
            val preloadDeadline = System.currentTimeMillis() + 60_000L
            while (!allChunksLoaded.isDone) {
                if (!chunkSource.pollTask()) {
                    if (System.currentTimeMillis() > preloadDeadline) {
                        ASSEMBLY_LOGGER.error(
                            "Batch assembly preload timed out after 60s with " +
                                "${preloadFutures.count { !it.isDone }}/${preloadFutures.size}" +
                                " chunks not FULL! Proceeding to the verification pass."
                        )
                        break
                    }
                    LockSupport.parkNanos(100_000L)
                }
            }
        } finally {
            BatchAssemblyFastPath.unregisterAll(preloadChunks)
        }

        for (cp in allDestChunkPoses) {
            if (chunkSource.getChunkNow(cp.x, cp.z) == null) {
                ASSEMBLY_LOGGER.error(
                    "Batch assembly preload: dest chunk $cp failed to reach FULL status via " +
                        "the fast path, falling back to a blocking vanilla load"
                )
                level.getChunk(cp.x, cp.z)
            }
        }

        val preloadLightEngine = chunkSource.lightEngine
        for (cp in allDestChunkPoses) {
            preloadLightEngine.setLightEnabled(cp, true)
            chunkSource.getChunkNow(cp.x, cp.z)?.setLightCorrect(true)
        }

        val preloadMs = System.currentTimeMillis() - preloadStart
        if (pendingAssemblies.size > 5) {
            ASSEMBLY_LOGGER.info("Batch assembly preload (${allDestChunkPoses.size} dest chunks): ${preloadMs}ms")
        }

        // Phase 3: Execute all block moves
        val phase3Start = System.currentTimeMillis()
        val discarded = mutableSetOf<ChunkPos>()
        for (pending in pendingAssemblies) {
            // Cache block states during filtering to avoid double getBlockState calls
            val filteredBlocksWithState = mutableListOf<Pair<BlockPos, BlockState>>()
            for (pos in pending.blocks) {
                val state = level.getBlockState(pos)
                if (!state.isAir && (!useVSBlacklist || !state.inAssemblyBlacklist())) {
                    filteredBlocksWithState.add(pos to state)
                }
            }

            if (filteredBlocksWithState.isEmpty()) {
                discarded.addAll(pending.destChunks)
                discardShip(level, pending.toShip, pending.destChunks)
                continue
            }

            val filteredBlocks = filteredBlocksWithState.map { it.first }.toSet()

            val fromId = pending.fromShip?.id ?: -1L
            val eventData = mutableMapOf<String, CompoundTag>()
            val oldMin = pending.minB.toJOMLD()
            val oldMax = pending.maxB.toJOMLD()
            val offset = pending.offset
            val fromCenter = pending.fromCenter

            val splitHold = (pending.fromShip as? LoadedServerShip)?.splitSettings()?.hold()
            try {
                VSAssemblyEvents.beforeCopy.emit(VSAssemblyEvents.BeforeCopy(level, oldMin, oldMax, fromCenter, pending.fromShip, filteredBlocks, eventData))

                val cornerOfShip = pending.destinationCorner
                val centerOfShip = cornerOfShip.toJOMLD().add(offset)

                val removeFlags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_SUPPRESS_DROPS or Block.UPDATE_MOVE_BY_PISTON

                val blockOffset = cornerOfShip.subtract(pending.minB)
                copyScheduledTicks(level, filteredBlocks, blockOffset)

                FractionalFluidLifecycle.beginMove(level, filteredBlocks, pending.fromShip, pending.toShip,
                    pending.minB, cornerOfShip, false).use { fluidTransfer ->
                if (filteredBlocksWithState.size <= 8 &&
                    filteredBlocks.none { MovedBlockEntityTags.controlsMovingEntities(level.getBlockEntity(it)) } &&
                    !mayOwnEntities(level, pending.minB, pending.maxB)) {
                    val destPositions = ArrayList<BlockPos>(filteredBlocksWithState.size)
                    val tags = filteredBlocksWithState.map { (pos, _) -> level.getBlockEntity(pos)?.saveWithFullMetadata() }
                    for ((index, entry) in filteredBlocksWithState.withIndex()) {
                        val (srcPos, state) = entry
                        val dx = srcPos.x - pending.minB.x
                        val dy = srcPos.y - pending.minB.y
                        val dz = srcPos.z - pending.minB.z
                        val destPos = BlockPos(cornerOfShip.x + dx, cornerOfShip.y + dy, cornerOfShip.z + dz)
                        destPositions.add(destPos)

                        level.getBlockEntity(srcPos)?.let {
                            if (it is Clearable) Clearable.tryClear(it) else MovedBlockEntityTags.clearBeforeRemoval(it)
                            level.removeBlockEntity(srcPos)
                        }
                        val srcChunk = level.getChunkAt(srcPos)
                        srcChunk.setBlockState(srcPos, Blocks.AIR.defaultBlockState(), false)

                        val destChunk = level.getChunkAt(destPos)
                        destChunk.setBlockState(destPos, state, false)
                        tags[index]?.let { tag ->
                            tag.putInt("x", destPos.x)
                            tag.putInt("y", destPos.y)
                            tag.putInt("z", destPos.z)
                            MovedBlockEntityTags.relocate(state, tag) { it.offset(blockOffset) }
                            level.getBlockEntity(destPos)?.load(tag)
                        }

                        updateBlock(level, srcPos, destPos, state)
                    }
                    settleMovedBlocks(level, filteredBlocks, blockOffset, true)

                    initSkyLightForShip(level, destPositions)
                    StructureMetadataRelocator.relocateStructureMetadata(level, filteredBlocks, pending.minB, pending.maxB, cornerOfShip)
                } else {
                    // Full StructureTemplate path for larger block sets
                    val template = StructureTemplate()
                    template as StructureTemplateFillFromVoxelSet
                    template.`vs$fillFromVoxelSet`(
                        level, filteredBlocks,
                        pending.fromShip,pending.fromShip?.let { listOf(it) } ?: emptyList(),
                        SingleItemMap(fromId, fromCenter, Vector3d()),
                        pending.minB, pending.maxB,
                        filteredBlocks
                    )
                    val playerVehicles = discardCapturedEntities(template)

                    for (pos in filteredBlocks) {
                        level.getBlockEntity(pos)?.let {
                            if (it is Clearable) Clearable.tryClear(it) else MovedBlockEntityTags.clearBeforeRemoval(it)
                            level.removeBlockEntity(pos)
                        }
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), removeFlags)
                    }
                    for (pos in filteredBlocks) {
                        level.chunkSource.lightEngine.checkBlock(pos)
                    }

                    val structureSettings = StructurePlaceSettings().addProcessor(
                        ICopyableProcessor(
                            SingleItemMap(fromId, pending.toShip.id, -1L) { it },
                            SingleItemMap(fromId, Pair(fromCenter, Vector3d(centerOfShip)), Pair(Vector3d(), Vector3d())),
                            cornerOfShip.subtract(pending.minB)
                        )
                    )
                    structureSettings.rotationPivot = cornerOfShip
                    structureSettings.knownShape = true

                    VSAssemblyEvents.onPasteBeforeBlocksAreLoaded.emit(
                        VSAssemblyEvents.OnPasteBeforeBlocksAreLoaded(level, pending.fromShip, pending.toShip, Pair(fromCenter, centerOfShip), eventData)
                    )
                    placeWithOneSplitRequest(level, pending.toShip) {
                        val placeFlags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE
                        template.placeInWorld(
                            level, cornerOfShip, cornerOfShip, structureSettings, level.random, placeFlags
                        )
                        settleMovedBlocks(level, filteredBlocks, blockOffset, true)
                    }
                    remountPlayers(template, playerVehicles)

                    StructureMetadataRelocator.relocateStructureMetadata(level, filteredBlocks, pending.minB, pending.maxB, cornerOfShip)

                    // Compute correct sky light for the ship using column-based shadows.
                    val destPositions2 = filteredBlocks.map { srcPos ->
                        val dx = srcPos.x - pending.minB.x
                        val dy = srcPos.y - pending.minB.y
                        val dz = srcPos.z - pending.minB.z
                        BlockPos(cornerOfShip.x + dx, cornerOfShip.y + dy, cornerOfShip.z + dz)
                    }
                    initSkyLightForShip(level, destPositions2)
                }

                // Both the small direct-move and template paths have moved this exact selection.
                fluidTransfer?.complete()
                transferRetainedWater(level, pending.fromShip, pending.toShip,
                    filteredBlocks, pending.minB, cornerOfShip)
                }

                if (filteredBlocks.all { level.getBlockState(it.offset(blockOffset)).isAir }) {
                    discarded.addAll(pending.destChunks)
                    discardShip(level, pending.toShip, pending.destChunks)
                    continue
                }

                // Set kinematics
                val posOffset = Vector3d(pending.toShip.inertiaData.centerOfMass)
                    .sub(Vector3d(centerOfShip))
                    .let { pending.fromShip?.shipToWorld?.transformDirection(it) ?: it }

                val oldScale = pending.fromShip?.transform?.scaling?.x() ?: 1.0
                (pending.toShip as VsiServerShip).unsafeSetKinematics(vsCore.newBodyKinematics(
                    splitVelocity(pending.fromShip, pending.fromCenter, posOffset),
                    pending.fromShip?.angularVelocity ?: Vector3d(),
                    vsCore.newBodyTransform(
                        (pending.fromShip?.shipToWorld?.transformPosition(Vector3d(fromCenter)) ?: fromCenter).add(posOffset),
                        pending.fromShip?.transform?.shipToWorldRotation ?: Quaterniond(),
                        Vector3d(scale * oldScale, scale * oldScale, scale * oldScale),
                        Vector3d(pending.toShip.inertiaData.centerOfMass)
                    )
                ))
                pending.toShip.isStatic = false
                if (pending.fromShip != null && !pending.fromShip.isStatic && scale == 1.0) {
                    pending.toShip.setSplitSource(pending.fromShip.id, fromCenter.sub(centerOfShip, Vector3d()))
                }

                results.add(AssembleContext(pending.toShip, fromCenter, centerOfShip))
            } finally {
                splitHold?.close()
            }
        }

        val phase3Ms = System.currentTimeMillis() - phase3Start
        if (pendingAssemblies.size > 5) {
            ASSEMBLY_LOGGER.info("Batch assembly phase 3 (move blocks for ${pendingAssemblies.size} ships): ${phase3Ms}ms (${phase3Ms / pendingAssemblies.size}ms/ship)")
        }

        // Phase 4: ONE batch executeIf callback for ALL ships
        val destChunkPoses = allDestChunkPoses - discarded
        val timeAtExecution = level.server.tickCount
        level.server.executeIf(
            { level.server.tickCount > timeAtExecution && (destChunkPoses.all(level::isChunkLoadedForVS) || level.server.tickCount - timeAtExecution > 60) }
        ) {
            if (level.server.tickCount - timeAtExecution > 60) {
                ASSEMBLY_LOGGER.warn("Batch assembly: timed out waiting for ${destChunkPoses.size} chunks")
            }
            // Resume chunk updates for ALL ships at once
            restartChunkUpdates(level, allChunkPosesJOML, discarded)
            // Batch connectivity updates for all destination chunks
            if (VSCoreConfig.SERVER.sp.enableConnectivity) {
                for (pos in destChunkPoses) {
                    val worldChunk = level.getChunk(pos.x, pos.z) ?: continue
                    val chunkSections = worldChunk.sections ?: continue
                    for (sectionY in 0 until worldChunk.sectionsCount) {
                        val sectionPos = Vector3i(pos.x, worldChunk.getSectionYFromSectionIndex(sectionY), pos.z)
                        val section = chunkSections[sectionY] ?: continue
                        if (section.hasOnlyAir()) continue
                        val update = section.toDenseVoxelUpdate(sectionPos, level)
                        level.shipObjectWorld.forceUpdateConnectivityChunk(
                            level.dimensionId, sectionPos.x, sectionPos.y, sectionPos.z, update
                        )
                    }
                }
            }
        }

        return results
    }

    fun isValidShipBlock(state: BlockState?) : Boolean {
        if (state == null) return false
        if (state.isAir) return false
        val block: Block = state.block
        //assembly blacklist check
        return !state.inAssemblyBlacklist()
    }

    @OptIn(GameTickOnly::class)
    fun deleteShip(level: ServerLevel, ship: ServerShip, deleteBlocks: Boolean, dropBlocks: Boolean): Int {
        if (level.shipObjectWorld.allShips.getById(ship.id) == null) return 0
        FractionalFluidLifecycle.releaseShip(level, ship)
        (ship as? LoadedServerShip)?.splitSettings()?.hold().use {
            if (deleteBlocks) {
                val aabb = ship.shipAABB ?: return 0
                aabb.forEach { x, y, z ->
                    if (dropBlocks)
                        level.destroyBlock(BlockPos(x, y, z), true)
                    else
                        level.setBlock(BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS)
                }
            }
            vsCore.deleteShips(level.shipObjectWorld, listOf(ship))
        }
        return 1
    }

    public class ICopyableProcessor(
        val oldShipIdToNewShipId: Map<ShipId, ShipId>,
        val centerPositions: Map<Long, Pair<Vector3d, Vector3d>>,
        /** How far every block moves (destination corner minus source corner), or null when unknown. */
        val blockOffset: Vec3i? = null
    ): StructureProcessor() {
        override fun processBlock(
            levelReader: LevelReader, oldBPos: BlockPos, newBPos: BlockPos,
            oldStructureBlockInfo: StructureTemplate.StructureBlockInfo,
            newStructureBlockInfo: StructureTemplate.StructureBlockInfo, structurePlaceSettings: StructurePlaceSettings
        ): StructureTemplate.StructureBlockInfo? {
            val nbt = newStructureBlockInfo.nbt
            if (nbt != null && blockOffset != null) {
                MovedBlockEntityTags.relocate(newStructureBlockInfo.state, nbt) { it.offset(blockOffset) }
            }
            val block = newStructureBlockInfo.state.block
            if (block !is ICopyableBlock) return newStructureBlockInfo
            block.onPaste((levelReader as ServerLevelAccessor).level, newBPos, newStructureBlockInfo.state, oldShipIdToNewShipId, centerPositions, mutableMapOf(), newStructureBlockInfo.nbt)
            return newStructureBlockInfo
        }

        // getType is used for referencing this processor from a datapack, which we don't need
        override fun getType(): StructureProcessorType<*>? = null
    }

    // Pre-computed "all sky light 15" DataLayer template (2048 bytes, every nibble = 0xF).
    // Cloning this is ~1000x faster than iterating 4096 voxels with DataLayer.set() per section.


    /**
     * Computes correct sky light for ship blocks using column shadows + BFS propagation.
     *
     * 1. Column pass: sky light 15 above all opaque blocks, 0 at and below them
     * 2. BFS pass: propagate light horizontally into shadow zones from lit neighbors
     *    (like vanilla's SkyLightEngine, but synchronous since checkBlock doesn't work
     *    for ship chunks on the threaded light engine)
     * 3. Queue the computed data via the light engine
     *
     * Optimized: uses a pre-filled "all 15" template and only modifies shadow columns,
     * avoiding 4096 iterations per section. For ships with no opaque blocks, skips BFS entirely.
     */
    internal fun initSkyLightForShip(level: ServerLevel, destPositions: List<BlockPos>) {
        if (destPositions.isEmpty()) return

        val lightEngine = level.chunkSource.lightEngine

        // Tell the light engine about each section that now has blocks.
        // During chunk generation (initializeLight), these sections were all air,
        // so the light engine doesn't know they contain blocks yet.
        val sectionPositions = destPositions.map {
            SectionPos.of(it)
        }.distinct()
        for (sp in sectionPositions) {
            lightEngine.updateSectionStatus(sp, false)
        }

        // Propagate sky light sources so the engine knows where sky light starts.
        // Include neighbor chunks — light changes at chunk boundaries need neighbors
        // to recompute to avoid one-side-dark rendering artifacts.
        val shipChunks = destPositions.map { ChunkPos(it) }.distinct()
        val chunksToLight = shipChunks.flatMap { cp ->
            (-1..1).flatMap { dx ->
                (-1..1).map { dz -> ChunkPos(cp.x + dx, cp.z + dz) }
            }
        }.distinct()
        for (cp in chunksToLight) {
            lightEngine.propagateLightSources(cp)
        }

        // Queue a checkBlock for every block position so the light engine
        // recomputes sky + block light around them
        for (pos in destPositions) {
            lightEngine.checkBlock(pos)
        }
    }
}
