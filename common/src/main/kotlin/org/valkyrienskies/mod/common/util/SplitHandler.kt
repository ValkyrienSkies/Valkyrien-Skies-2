package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.core.Vec3i
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.assembly.ShipAssembler
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getLevelFromDimensionId
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.compat.LoadedMods
import org.valkyrienskies.mod.compat.create.steamEngineConnections
import org.valkyrienskies.mod.util.logger
import java.util.Collections
import java.util.function.Consumer

@OptIn(GameTickOnly::class)
class SplitHandler(private val doEdges: Boolean, private val doCorners: Boolean) {

    private val splitQueue = SplitQueue()
    private val shipsWithSuppressedSplitRequests = HashMap<Level, MutableSet<ShipId>>()

    fun withoutQueuingSplits(level: ServerLevel, shipIds: Set<ShipId>, action: Runnable) {
        if (shipIds.isEmpty()) {
            action.run()
            return
        }
        val suppressed = shipsWithSuppressedSplitRequests.getOrPut(level) { HashSet() }
        val added = shipIds.filterTo(HashSet()) { suppressed.add(it) }
        try {
            action.run()
        } finally {
            suppressed.removeAll(added)
            if (suppressed.isEmpty()) shipsWithSuppressedSplitRequests.remove(level)
        }
    }

    fun queueSplit(level: Level, shipId: ShipId?) = queueSplit(level, shipId, null)

    fun recheckAfterContraption(level: ServerLevel, shipId: ShipId) {
        val world = level.shipObjectWorld
        val loaded = world.loadedShips.getById(shipId)
        val settings = if (loaded != null) loaded.splitSettings() else {
            val ship = world.allShips.getById(shipId) as? VsiServerShip ?: return
            ship.getAttachmentBeforeLoad(SplittingDisablerAttachment::class.java)
                ?: SplittingDisablerAttachment(true).also { ship.setAttachmentBeforeLoad(it) }
        }
        settings.requestRecheck()
        if (loaded != null && settings.recheckOnLoad) {
            val source = level.server.getLevelFromDimensionId(loaded.chunkClaimDimension) ?: return
            queueSplit(source, shipId)
        }
    }

    internal fun queueSplit(level: Level, shipId: ShipId?, assemblyBounds: AABBic?) {
        if (shipId == null || shipsWithSuppressedSplitRequests[level]?.contains(shipId) == true) return
        SPLITLOGGER.logger.debug("[split-debug] queueSplit requested: ship=$shipId dim=${level.dimensionId}")
        val grace = VSGameConfig.SERVER.defaultSplitGraceTimer
        val awaitingLoad = grace <= 0 && level is ServerLevel && level.shipObjectWorld.loadedShips.getById(shipId) == null
        splitQueue.queue(level.dimensionId, shipId, if (awaitingLoad) 1 else grace, assemblyBounds)
    }

    fun tick(level: ServerLevel) {
        for ((shipId, request) in splitQueue.tick(level.dimensionId)) {
            split(level, shipId, request.after, request.assemblyBounds)
        }
    }

    fun split(level: Level, shipId: ShipId, after: Consumer<ServerShip>? = null) {
        if (level is ServerLevel) split(level, shipId, after, null)
    }

    private fun split(level: ServerLevel, shipId: ShipId, after: Consumer<ServerShip>?, assemblyBounds: AABBic?) {
        val loadedShip: LoadedServerShip = level.shipObjectWorld.loadedShips.getById(shipId) ?: return
        val settings = loadedShip.splitSettings()
        if (!settings.canSplit()) {
            if (settings.isBusy) splitQueue.queue(level.dimensionId, shipId, 0, assemblyBounds, after)
            return
        }

        val bounds = assemblyBounds?.takeIf { it == loadedShip.shipAABB }
        val sections = collectShipSections(level, loadedShip, bounds) ?: run {
            // Give missing chunks time to load before the next scan.
            splitQueue.queue(level.dimensionId, shipId, maxOf(20, VSGameConfig.SERVER.defaultSplitGraceTimer), bounds)
            return
        }
        settings.completeRecheck()
        if (sections.areFaceConnected()) return
        val allBlocks = sections.collectBlocks(includeLight = false)
        if (allBlocks.size <= 1) return

        val links = if (LoadedMods.create) steamEngineConnections(level, loadedShip, allBlocks) else emptyMap()
        val components = connectedComponents(allBlocks, links)
        SPLITLOGGER.logger.debug("[split-debug] BFS: ${components.size} component(s) from ${allBlocks.size} blocks")
        if (components.size <= 1) return // still one connected piece -> no split

        components.sortByDescending { it.size }
        val gtpa = ValkyrienSkiesMod.getOrCreateGTPA(level.dimensionId)
        val joints = gtpa.getAllJoints().toMutableMap()
        val persisted = level.shipObjectWorld.persistedJointStore
        persisted.getJointIdsForShip(shipId).forEach { id -> persisted.getJoint(id)?.let { joints.putIfAbsent(id, it) } }
        val anchors = joints.values.flatMap { joint ->
            buildList {
                if (joint.shipId0 == shipId) add(SplitOwnership.Anchor(joint.pose0.pos,
                    joint.shipId1 == null || level.shipObjectWorld.allShips.getById(joint.shipId1!!)?.isStatic == true))
                if (joint.shipId1 == shipId) add(SplitOwnership.Anchor(joint.pose1.pos,
                    joint.shipId0 == null || level.shipObjectWorld.allShips.getById(joint.shipId0!!)?.isStatic == true))
            }
        }
        val retained = SplitOwnership.retainedComponent(components, anchors, settings.retainedBlock)
        Collections.swap(components, 0, retained)
        settings.hold().use {
            for (i in 1 until components.size) {
                val comp = components[i]
                if (comp.isEmpty()) continue
                val newShip = ShipAssembler.assembleToShip(level, comp, 1.0)
                SPLITLOGGER.logger.debug("[split-debug] split off new ship ${newShip.id} (${comp.size} blocks)")
                after?.accept(newShip)
            }
        }
    }

    internal fun connectedComponents(
        blocks: Set<BlockPos>, links: Map<BlockPos, List<BlockPos>>
    ): MutableList<MutableSet<BlockPos>> {
        val offsets = getOffsets(doEdges, doCorners)
        val remaining = HashSet(blocks)
        val components = ArrayList<MutableSet<BlockPos>>()
        while (remaining.isNotEmpty()) {
            val start = remaining.iterator().next()
            remaining.remove(start)
            val comp = HashSet<BlockPos>().apply { add(start) }
            val stack = ArrayDeque<BlockPos>().apply { addLast(start) }
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                for (off in offsets) {
                    val nb = cur.offset(off.x, off.y, off.z)
                    if (remaining.remove(nb)) {
                        comp.add(nb)
                        stack.addLast(nb)
                    }
                }
                for (linked in links[cur].orEmpty()) {
                    if (remaining.remove(linked)) {
                        comp.add(linked)
                        stack.addLast(linked)
                    }
                }
            }
            components.add(comp)
        }
        return components
    }

    companion object {

        val SPLITLOGGER = logger("(Valkyrien Skies) kitkat factory")

        val offsetsToCheck: ArrayList<Vec3i> = arrayListOf(
            Vec3i(1, 0, 0),
            Vec3i(-1, 0, 0),
            Vec3i(0, 1, 0),
            Vec3i(0, -1, 0),
            Vec3i(0, 0, 1),
            Vec3i(0, 0, -1)
        )

        fun getOffsets(doEdges: Boolean, doCorners: Boolean): ArrayList<Vec3i> {
            val list = ArrayList<Vec3i>(offsetsToCheck)
            if (doEdges) { //later: check block edge connectivity config
                list.add(Vec3i(1, 1, 0))
                list.add(Vec3i(1, -1, 0))
                list.add(Vec3i(-1, 1, 0))
                list.add(Vec3i(-1, -1, 0))
                list.add(Vec3i(1, 0, 1))
                list.add(Vec3i(1, 0, -1))
                list.add(Vec3i(-1, 0, 1))
                list.add(Vec3i(-1, 0, -1))
                list.add(Vec3i(0, 1, 1))
                list.add(Vec3i(0, 1, -1))
                list.add(Vec3i(0, -1, 1))
                list.add(Vec3i(0, -1, -1))
            }
            if (doCorners) { //later: check block corner connectivity config
                list.add(Vec3i(1, 1, 1))
                list.add(Vec3i(1, 1, -1))
                list.add(Vec3i(1, -1, 1))
                list.add(Vec3i(1, -1, -1))
                list.add(Vec3i(-1, 1, 1))
                list.add(Vec3i(-1, 1, -1))
                list.add(Vec3i(-1, -1, 1))
                list.add(Vec3i(-1, -1, -1))
            }
            return list
        }
    }
}
