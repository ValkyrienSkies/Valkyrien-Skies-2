package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
import org.joml.Matrix4dc
import org.joml.Vector2d
import org.joml.Vector2dc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.VsBeta
import org.valkyrienskies.core.api.VsCoreApi
import org.valkyrienskies.core.api.physics.CollisionSummary
import org.valkyrienskies.core.api.physics.CollisionSummaryFrame
import org.valkyrienskies.core.api.physics.CollisionSummarySubscription
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.impl.api_impl.config.ConfigPhysicsBackendType
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.config.MassDatapackResolver
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.util.CollisionEffectHandler.Impact
import org.valkyrienskies.mod.common.vsPipeline
import org.valkyrienskies.mod.util.logger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs

internal interface CollisionEffect {
    val enabled: Boolean

    /** [energy] (J) is before the bounce, so [Impact.energy] can be lower. */
    fun wants(energy: Double): Boolean

    /** Returns whether it had an effect, which starts the pair's cooldown. */
    fun onImpact(level: ServerLevel, impact: Impact): Boolean

    /** Clear what was gathered here, as another level's impacts come next. */
    fun finish(level: ServerLevel)
}

object CollisionEffectHandler {
    private const val COOLDOWN_TICKS = 5
    // Depths into each body at which to look for a collision's block.
    // The first is within 1 pixel thickness.
    private val DEPTHS = doubleArrayOf(0.03, 0.1, 0.3)
    // Distances (blocks) sideways from the contact point at which to look for both bodies' blocks.
    // The point often sits on a block's corner, and against terrain up to half a block outside the ship.
    private val REACHES = doubleArrayOf(0.05, 0.3, 0.55)
    // Directions along the contact surface to search in, diagonals first
    private val DIRECTIONS = listOf<Vector2dc>(Vector2d(1.0, 1.0), Vector2d(1.0, -1.0), Vector2d(-1.0, 1.0), Vector2d(-1.0, -1.0),
        Vector2d(1.0, 0.0), Vector2d(-1.0, 0.0), Vector2d(0.0, 1.0), Vector2d(0.0, -1.0))

    /**
     * The body [id] in an impact.
     * [toShip] is null for a body with no blocks, such as a physics entity.
     */
    internal class Side(val id: ShipId, val toShip: Matrix4dc?) {
        /** The first partial block whose space, but not whose shape, the search reached. */
        var near: BlockPos? = null
    }

    /** Bodies meeting at [approach] (m/s), pushed apart by [impulse] (Ns), bounce included. */
    internal class Hit(val a: Side, val b: Side, val point: Vector3dc, val normal: Vector3dc,
        val approach: Double, val impulse: Double) {
        val strength = impulse * approach
    }

    internal class Impact(val hit: Hit, val struck: List<BlockPos>, val states: List<BlockState>,
        val densities: List<Double>, val restitution: Double, val energy: Double)

    private class LastHit(val time: Long, val strength: Double)

    private class Registered(val effect: CollisionEffect) {
        val last = HashMap<Pair<ShipId, ShipId>, LastHit>()

        fun cooling(pair: Pair<ShipId, ShipId>, hit: Hit, now: Long) =
            last[pair]?.let { now - it.time < COOLDOWN_TICKS && hit.strength <= it.strength } == true
    }

    /** The collision frames of one level, asked for again only when the physics engine changes. */
    @OptIn(PhysTickOnly::class)
    private class Feed(private val level: PhysLevel) {
        private var subscription: CollisionSummarySubscription? = null
        private var refusedBy: ConfigPhysicsBackendType? = null

        fun read(): CollisionSummaryFrame? {
            subscription?.let { return it.read() }
            val engine = ValkyrienSkiesMod.currentServer?.vsPipeline?.getPhysicsBackendType()
            if (engine == refusedBy) return null
            try {
                subscription = level.subscribeCollisionSummaries()
            } catch (e: RuntimeException) {
                refusedBy = engine
                logger.debug("No collision effects from $engine", e)
            }
            return null
        }

        fun close() {
            subscription?.close()
        }
    }

    private val hits = ConcurrentHashMap<DimensionId, ConcurrentLinkedQueue<Hit>>()
    private val feeds = ConcurrentHashMap<PhysLevel, Feed>()
    @Volatile
    private var effects = arrayOf<Registered>()
    private val logger by logger()

    internal fun register(effect: CollisionEffect) {
        effects += Registered(effect)
    }

    @OptIn(VsBeta::class)
    fun init(core: VsCoreApi) {
        core.physTickEvent.on { event -> readCollisions(event.world) }
        // vs-core only publishes collision frames while something listens for collisions
        core.collisionStartEvent.on { }
        // Ship ids and game times start again in the next world
        VSGameEvents.serverStopped.on { _, _ ->
            hits.clear()
            effects.forEach { it.last.clear() }
            feeds.clear()
        }
    }

    private fun wanted(energy: Double): Boolean {
        for (registered in effects) if (registered.effect.enabled && registered.effect.wants(energy)) return true
        return false
    }

    private fun readCollisions(level: PhysLevel) {
        if (effects.none { it.effect.enabled }) {
            feeds.remove(level)?.close()
            hits.remove(level.dimension)
            return
        }
        val frame = feeds.computeIfAbsent(level, ::Feed).read() ?: return
        for (collision in frame.collisions) onCollision(level, collision)
    }

    private fun onCollision(level: PhysLevel, collision: CollisionSummary) {
        // Segment 0 is a body's blocks, and other segments are added shapes
        if (collision.segment0 != 0 && collision.segment1 != 0) return
        val approach = collision.peakClosingSpeed
        val impulse = abs(collision.impulse.dot(collision.normal))
        // A scrape has no closing speed, so it stops here
        if (!wanted(0.5 * impulse * approach)) return
        hits.computeIfAbsent(level.dimension) { ConcurrentLinkedQueue() }.offer(
            Hit(side(level, collision.body0, collision.segment0), side(level, collision.body1, collision.segment1),
                collision.point, collision.normal, approach, impulse))
    }

    private fun side(level: PhysLevel, id: ShipId, segment: Int) =
        Side(id, if (segment == 0) level.getShipById(id)?.transform?.toModel else null)

    fun tick(level: ServerLevel) {
        val queue = hits[level.dimensionId] ?: return
        val active = effects.filter { it.effect.enabled }
        if (active.isEmpty()) return
        val now = level.gameTime
        // Hardest first, as within its cooldown a pair only has an effect again for a harder hit
        val pending = generateSequence(queue::poll).sortedByDescending { it.strength }
        for (hit in pending) {
            // Per pair, so a ship many others land on has its effects for each of them
            val pair = minOf(hit.a.id, hit.b.id) to maxOf(hit.a.id, hit.b.id)
            var impact: Impact? = null
            for (registered in active) {
                if (!registered.effect.wants(0.5 * hit.strength) || registered.cooling(pair, hit, now)) continue
                impact = impact ?: resolve(level, hit) ?: break
                // A hit the effect did nothing with does not start the pair's cooldown
                if (registered.effect.onImpact(level, impact)) registered.last[pair] = LastHit(now, hit.strength)
            }
        }
        for (registered in active) {
            registered.last.values.removeIf { now - it.time >= COOLDOWN_TICKS }
            registered.effect.finish(level)
        }
    }

    private fun resolve(level: ServerLevel, hit: Hit): Impact? {
        val struck = struckBlocks(level, hit)
        val states = struck.map(level::getBlockState)
        // The pair bounces with its blocks' average elasticity, so a perfectly elastic block still loses energy
        val restitution = if (states.isEmpty()) 0.0 else states.map {
            MassDatapackResolver.getBlockStateElasticity(it) ?: VSGameConfig.SERVER.defaultBlockElasticity
        }.average().coerceAtMost(1.0)
        // Kinetic energy the bounce does not give back
        val energy = 0.5 * hit.impulse * hit.approach * (1.0 - restitution)
        val densities = states.map { BlockStateInfo.get(it)?.first ?: 0.0 }
        if (densities.sum() <= 0.0) return null
        return Impact(hit, struck, states, densities, restitution, energy)
    }

    /** The blocks that met in [hit], at the first spot where both bodies have one, else the first found of each. */
    private fun struckBlocks(level: ServerLevel, hit: Hit): List<BlockPos> {
        val aBlocks = hit.a.toShip != null
        val bBlocks = hit.b.toShip != null
        val across = Vector3d().orthogonalizeUnit(hit.normal)
        val across2 = Vector3d(hit.normal).cross(across)
        // The normal points out of b into a
        val intoB = Vector3d(hit.normal).negate()
        val spot = Vector3d()
        var firstA: BlockPos? = null
        var firstB: BlockPos? = null
        for (reach in REACHES) for (direction in DIRECTIONS) {
            spot.set(hit.point).fma(reach * direction.x(), across).fma(reach * direction.y(), across2)
            val a = if (aBlocks) block(level, hit.a, spot, hit.normal) else null
            val b = if (bBlocks && (a != null || firstB == null)) block(level, hit.b, spot, intoB) else null
            if (a != null && b != null) return listOf(a, b)
            firstA = firstA ?: a
            firstB = firstB ?: b
            // The other body has no blocks to find
            if (!bBlocks && a != null || !aBlocks && b != null) return listOfNotNull(a, b)
        }
        // The physics can hit a small block, such as a bell, at the corners of its whole block space
        return listOfNotNull(firstA ?: hit.a.near, firstB ?: hit.b.near)
    }

    private fun block(level: ServerLevel, side: Side, spot: Vector3dc, inward: Vector3dc): BlockPos? {
        val at = Vector3d()
        for (depth in DEPTHS) {
            inward.mul(depth, at).add(spot)
            side.toShip?.transformPosition(at)
            val pos = BlockPos.containing(at.x, at.y, at.z)
            if (!level.hasChunkAt(pos)) continue
            val state = level.getBlockState(pos)
            if (state.isAir) continue
            if (state.isCollisionShapeFullBlock(level, pos)) return pos
            // Ships also collide with solid blocks that players walk through, such as signs
            val shape = if (state.isSolid) state.getShape(level, pos) else state.getCollisionShape(level, pos)
            if (shape.toAabbs().any { it.contains(at.x - pos.x, at.y - pos.y, at.z - pos.z) }) return pos
            if (!shape.isEmpty) side.near = side.near ?: pos
        }
        return null
    }
}
