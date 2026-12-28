package org.valkyrienskies.mod.compat.ae2

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getEnclosingShip
import org.valkyrienskies.mod.common.getShipMountedTo
import org.valkyrienskies.mod.common.getShipStoodOn
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.PistonSweep
import org.valkyrienskies.mod.common.util.ShipBlockSection
import org.valkyrienskies.mod.common.util.forEachBlock
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toMinecraft
import org.valkyrienskies.mod.common.vsCore

@OptIn(GameTickOnly::class)
object SpatialShipTransfer {
    private val logger = LogUtils.getLogger()

    private class Region(
        val level: ServerLevel, val origin: BlockPos, size: BlockPos, val empty: BlockState? = null
    ) {
        val bounds = AABB(origin, origin.offset(size))
        val ships = linkedMapOf<ShipId, ServerShip>()
    }

    private class Rejection(val reason: String, val ship: ShipId)

    @JvmStatic
    fun prepare(
        level: ServerLevel, origin: BlockPos, storage: ServerLevel, plot: BlockPos, size: BlockPos, matrix: BlockState
    ): Runnable? {
        val world = Region(level, origin, size)
        val cell = Region(storage, plot, size, matrix)
        val actions = mutableListOf<Runnable>()
        val rejection = inspect(world, cell) ?: inspect(cell, world) ?:
            plan(world, cell, actions) ?: plan(cell, world, actions)
        if (rejection != null) {
            val message = Component.translatable("message.valkyrienskies.spatial.${rejection.reason}", rejection.ship)
            logger.warn("Spatial IO cancelled at {} in {} for ship {} ({})", origin, level.dimensionId,
                rejection.ship, rejection.reason)
            val nearby = world.bounds.inflate(16.0)
            level.players().filter { nearby.contains(it.position()) }.forEach { it.displayClientMessage(message, true) }
            return null
        }
        return Runnable { actions.forEach { it.run() } }
    }

    private fun inspect(from: Region, to: Region): Rejection? {
        val level = from.level
        val world = level.shipObjectWorld
        val offset = to.origin.subtract(from.origin)
        val candidates = world.allShips.getIntersecting(from.bounds.toJOML(), level.dimensionId).toList()
        for (ship in candidates) {
            val hull = SpatialHull(from.bounds, ship.shipToWorld)
            val sections = ArrayList<ShipBlockSection>()
            ship.activeChunksSet.forEach { x, z ->
                val chunk = level.getChunk(x, z)
                for ((i, section) in chunk.sections.withIndex()) {
                    if (section.hasOnlyAir()) continue
                    val y = chunk.getSectionYFromSectionIndex(i) shl 4
                    sections.add(ShipBlockSection(x shl 4, y, z shl 4, section))
                }
            }
            sections.forEachBlock(true) { x, y, z ->
                hull.add(BlockPos(x, y, z)) { bounds, overlaps ->
                    blocked(to, offset, bounds, overlaps)
                }
                if (hull.crossesBoundary) return Rejection("boundary", ship.id)
                if (hull.obstructed) return Rejection("blocked", ship.id)
            }
            if (hull.inside) from.ships[ship.id] = ship
        }
        val ids = from.ships.keys
        if (ids.isEmpty()) return null
        for (entity in level.allEntities) {
            if (entity.isRemoved) continue
            val mounted = getShipMountedTo(entity)?.id
            if (mounted != null && mounted in ids) return Rejection("occupied", mounted)
            if (entity !is LivingEntity) continue
            val standing = entity.getEnclosingShip()?.id ?: entity.getShipStoodOn()?.id
            if (standing != null && standing in ids) return Rejection("occupied", standing)
        }
        val persisted = world.persistedJointStore
        val joints = ValkyrienSkiesMod.getOrCreateGTPA(level.dimensionId).getAllJoints().toMutableMap()
        for (id in ids) {
            for (jointId in persisted.getJointIdsForShip(id)) {
                persisted.getJoint(jointId)?.let { joints.putIfAbsent(jointId, it) }
            }
        }
        for (joint in joints.values) {
            val first = joint.shipId0
            val second = joint.shipId1
            if (first != null && first in ids && second !in ids) return Rejection("joint", first)
            if (second != null && second in ids && first !in ids) return Rejection("joint", second)
        }
        return null
    }

    private fun blocked(to: Region, offset: BlockPos, bounds: AABB, overlaps: (AABB) -> Boolean): Boolean {
        val level = to.level
        val target = bounds.move(offset)
        if (target.minY < level.minBuildHeight || target.maxY > level.maxBuildHeight ||
            target.minX < level.worldBorder.minX || target.maxX > level.worldBorder.maxX ||
            target.minZ < level.worldBorder.minZ || target.maxZ > level.worldBorder.maxZ) return true
        val min = BlockPos.containing(target.minX, target.minY - 1.0, target.minZ)
        val max = BlockPos.containing(target.maxX, target.maxY, target.maxZ)
        for (pos in BlockPos.betweenClosed(min, max)) {
            val state = level.getBlockState(pos)
            if (state.isAir || state === to.empty) continue
            val relative = pos.subtract(offset)
            if (state.getCollisionShape(level, pos).toAabbs().any { overlaps(it.move(relative)) }) return true
        }
        return false
    }

    private fun plan(from: Region, to: Region, actions: MutableList<Runnable>): Rejection? {
        val world = from.level.shipObjectWorld
        val offset = to.origin.subtract(from.origin)
        val planned = mutableSetOf<ShipId>()
        for ((id, ship) in from.ships) {
            if (id in planned) continue
            val group = world.persistedJointStore.getConnectedShipIds(id)
            if (!from.ships.keys.containsAll(group)) return Rejection("joint", id)
            val state = ship.kinematics
            val target = Vector3d(state.position).add(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble())
            val data = vsCore.newShipTeleportData(target, state.rotation, state.velocity, state.angularVelocity,
                to.level.dimensionId)
            val move = try {
                world.prepareShipTeleport(ship, data, group)
            } catch (ex: IllegalArgumentException) {
                logger.warn("Cannot prepare ship {} for spatial storage", id, ex)
                null
            } ?: return Rejection("unavailable", id)
            actions.add(move)
            planned.addAll(group)
        }
        return null
    }
}

internal class SpatialHull(private val region: AABB, private val transform: Matrix4dc) {
    private val interior = region.deflate(1e-6)
    private var outside = false
    var inside = false
        private set
    var obstructed = false
        private set
    val crossesBoundary get() = inside && outside

    fun add(pos: BlockPos, blocked: (AABB, (AABB) -> Boolean) -> Boolean) {
        val local = AABB(pos)
        val bounds = local.toJOML().transform(transform).toMinecraft()
        val fits = bounds.minX >= region.minX - 1e-6 && bounds.maxX <= region.maxX + 1e-6 &&
            bounds.minY >= region.minY - 1e-6 && bounds.maxY <= region.maxY + 1e-6 &&
            bounds.minZ >= region.minZ - 1e-6 && bounds.maxZ <= region.maxZ + 1e-6
        if (!fits) {
            outside = true
            if (bounds.intersects(interior) && PistonSweep(local, transform).intersects(interior)) inside = true
            return
        }
        inside = true
        val hull = PistonSweep(local, transform)
        obstructed = obstructed || blocked(bounds) { bounds.intersects(it) && hull.intersects(it.deflate(1e-6)) }
    }
}
