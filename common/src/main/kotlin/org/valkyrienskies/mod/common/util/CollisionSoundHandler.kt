package org.valkyrienskies.mod.common.util

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockState
import org.joml.Matrix3d
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.VsBeta
import org.valkyrienskies.core.api.VsCoreApi
import org.valkyrienskies.core.api.events.CollisionEvent
import org.valkyrienskies.core.api.physics.ContactPoint
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.mod.common.config.ImpactSoundResolver
import org.valkyrienskies.mod.common.config.MassDatapackResolver
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.networking.PacketCollisionSound
import org.valkyrienskies.mod.common.networking.VsMessages
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.toWorldCoordinates
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** Physically based collision sound handling. */
object CollisionSoundHandler {
    // Energy (J) an impact dissipates to sound at volume 1: about a 22 t ship landing flat at 6 m/s. Amplitude goes
    // as the root of the energy, and Minecraft's volume is amplitude: above 1 it carries further, not louder
    private const val FULL_ENERGY = 1.5e5
    // Volume below which an impact is not heard
    private const val FAINTEST = 0.03
    // Effective mass (kg) and speed (m/s) at which a block sounds at its own pitch. A Hertz contact lasts
    // ~ (m^2 / v)^(1/5): heavier is longer and deeper, faster is shorter and brighter
    private const val PITCH_MASS = 1e4
    private const val PITCH_SPEED = 6.0
    // A sample played much slower or faster sounds wrong rather than larger or smaller
    private const val LOWEST_PITCH = 0.75f
    private const val HIGHEST_PITCH = 1.4f
    // Impulse from which the block's place sound replaces its fall sound
    private const val PLACE_FROM = 3e4
    private const val MAX_SEPARATION = 0.05
    private const val COOLDOWN_TICKS = 5
    private const val EDGE = 0.02
    // How far into each body along the normal its block is looked for, and then the other way in case the normal's
    // sign is not as expected
    private val PROBES = doubleArrayOf(0.1, 0.3, -0.1, -0.3)
    // Offsets across the normal: a terrain contact sits at its terrain block's centre, up to half a block off the hull
    private val SPREAD = doubleArrayOf(0.0, 0.0, 0.5, 0.0, -0.5, 0.0, 0.0, 0.5, 0.0, -0.5, 0.5, 0.5, 0.5, -0.5, -0.5, 0.5, -0.5, -0.5)
    // Impacts of one tick closer than this (blocks) with the same block sound play as one: a crash of many ships
    // sounds as one great impact, and takes few of the client's sound channels
    private const val MERGE = 4.0

    /** One side of a contact, the body [id]: probe points in that ship's frame, or the world's if it is no ship. */
    private class Side(val id: ShipId, val ship: Boolean, val points: DoubleArray?)

    /** [stop] is the impulse (Ns) that would just stop the bodies closing; restitution adds to it. */
    private class Hit(val dimension: DimensionId, val a: Side, val b: Side, val approach: Double, val stop: Double)

    /**
     * One tick's impacts near each other on blocks with the same [small] and [large] sounds and [volume]. Separate impacts add their
     * [energy], as incoherent sounds do; [position] and [pitch] are energy-weighted, and the largest [impulse] picks the
     * sound.
     */
    private class Merged(val small: SoundEvent, val large: SoundEvent, val volume: Float, val position: Vector3d,
        var energy: Double, var pitch: Double, var impulse: Double)

    private val hits = ConcurrentLinkedQueue<Hit>()
    private val lastSound = HashMap<Pair<ShipId, ShipId>, Long>()

    /** A block's sound type where it stands; Forge lets it depend on the place. */
    @JvmField
    var soundTypeAt: (BlockState, ServerLevel, BlockPos) -> SoundType = { state, _, _ -> state.soundType }

    @OptIn(VsBeta::class)
    fun init(core: VsCoreApi) {
        core.collisionStartEvent.on(::onCollision)
        // A ship already against the ground meets a new world block as a lasting contact, not a new one
        core.collisionPersistEvent.on(::onCollision)
        // Ship ids and game times start again in the next world
        VSGameEvents.serverStopped.on { _, _ ->
            hits.clear()
            lastSound.clear()
        }
    }

    @OptIn(VsBeta::class)
    private fun onCollision(event: CollisionEvent) {
        if (!VSGameConfig.SERVER.ShipCollisionSounds.enabled) return
        var approach = 0.0
        var best: ContactPoint? = null
        // Closing points share the blow: it acts at their closing-weighted centre, so a flat landing turns no ship
        val centre = Vector3d()
        var weight = 0.0
        for (contact in event.contactPoints) {
            if (contact.separation > MAX_SEPARATION || contact.body0SegmentId != 0 && contact.body1SegmentId != 0) continue
            // The normal points out of B into A; a negative speed along it closes the bodies
            val v = contact.velocity
            val n = contact.normal
            val closing = -(v.x() * n.x() + v.y() * n.y() + v.z() * n.z())
            if (closing <= 0.0) continue
            centre.fma(closing, contact.position)
            weight += closing
            if (closing > approach) {
                approach = closing
                best = contact
            }
        }
        val contact = best ?: return
        centre.div(weight)
        val mobility = mobility(event.physLevel, event.shipIdA, centre, contact.normal) +
            mobility(event.physLevel, event.shipIdB, centre, contact.normal)
        if (mobility <= 0.0) return
        val stop = approach / mobility
        // Even with no bounce and at the loudest a datapack allows, the most the impact can give off
        if (0.5 * stop * approach * ImpactSoundResolver.loudest < FAINTEST * FAINTEST * FULL_ENERGY) return
        fun side(ship: ShipId, sign: Double, segment: Int): Side {
            // Only segment 0 is made of blocks
            if (segment != 0) return Side(ship, false, null)
            val toShip = event.physLevel.getShipById(ship)?.worldToShip
            val n = contact.normal
            val notX = abs(n.x()) < 0.9
            val across = Vector3d(if (notX) 1.0 else 0.0, if (notX) 0.0 else 1.0, 0.0).cross(n).normalize()
            val across2 = Vector3d(n).cross(across)
            val points = DoubleArray(PROBES.size * SPREAD.size / 2 * 3)
            val point = Vector3d()
            var i = 0
            for (depth in PROBES) for (s in SPREAD.indices step 2) {
                n.mul(sign * depth, point).add(contact.position).fma(SPREAD[s], across).fma(SPREAD[s + 1], across2)
                toShip?.transformPosition(point)
                points[i++] = point.x
                points[i++] = point.y
                points[i++] = point.z
            }
            return Side(ship, toShip != null, points)
        }
        hits.offer(Hit(event.dimensionId, side(event.shipIdA, 1.0, contact.body0SegmentId), side(event.shipIdB, -1.0, contact.body1SegmentId),
            approach, stop))
    }

    /**
     * How far a unit impulse along [normal] at [point] changes body [id]'s speed there: 1/m plus the turn, through the
     * inertia, about its centre of mass. Static bodies and the ground do not move; other physics bodies only shift.
     */
    @OptIn(VsBeta::class)
    private fun mobility(level: PhysLevel, id: ShipId, point: Vector3dc, normal: Vector3dc): Double {
        val ship = level.getShipById(id) ?: return level.getBodyById(id)?.takeUnless { it.isStatic }?.let { 1.0 / it.inertiaData.mass } ?: 0.0
        if (ship.isStatic) return 0.0
        val arm = ship.transform.shipToWorld.transformPosition(Vector3d(ship.centerOfMass)).sub(point).negate()
        val turn = ship.transform.shipToWorldRotation.transformInverse(arm.cross(normal))
        return 1.0 / ship.mass + turn.dot(ship.momentOfInertia.invert(Matrix3d()).transform(Vector3d(turn)))
    }

    fun tick(level: ServerLevel) {
        val now = level.gameTime
        val merged = ArrayList<Merged>()
        val pending = ArrayList<Hit>()
        val others = ArrayList<Hit>()
        while (true) {
            val hit = hits.poll() ?: break
            (if (hit.dimension == level.dimensionId) pending else others).add(hit)
        }
        // The cooldown below keeps the first of a pair's hits: let it be the hardest
        pending.sortByDescending { it.stop * it.approach }
        for (hit in pending) {
            // Per pair, so a ship many others land on sounds for each of them
            val pair = minOf(hit.a.id, hit.b.id) to maxOf(hit.a.id, hit.b.id)
            if (lastSound[pair]?.let { now - it < COOLDOWN_TICKS } == true) continue
            val struck = listOfNotNull(block(level, hit.a), block(level, hit.b))
            val states = struck.map(level::getBlockState)
            val types = struck.mapIndexed { i, pos -> soundTypeAt(states[i], level, pos) }
            val restitution = states.maxOfOrNull {
                MassDatapackResolver.getBlockStateElasticity(it) ?: VSGameConfig.SERVER.defaultBlockElasticity
            }?.coerceAtMost(1.0) ?: 0.0
            val impulse = hit.stop * (1.0 + restitution)
            // Kinetic energy the impact takes out of the bodies: what the bounce does not give back
            val energy = 0.5 * hit.stop * hit.approach * (1.0 - restitution * restitution)
            val pitch = (hit.approach / PITCH_SPEED).pow(0.2) * (hit.stop / hit.approach / PITCH_MASS).pow(-0.4)
            // The denser side rings, the softer one takes the blow quietly: each sounds its density's share
            val densities = states.map { MassDatapackResolver.getBlockStateMass(it) ?: VSGameConfig.SERVER.defaultBlockMass }
            val density = densities.sum()
            if (density <= 0.0) continue
            val sounds = struck.indices.map { ImpactSoundResolver.sounds(states[it], types[it]) }
            val shares = struck.indices.map { energy * densities[it] / density * sounds[it].loudness }
            // A hit no one hears does not hold off the pair's next one
            if (struck.indices.none { types[it].volume * sqrt(shares[it] / FULL_ENERGY) >= FAINTEST }) continue
            lastSound[pair] = now
            for ((i, pos) in struck.withIndex()) {
                val share = shares[i]
                if (share <= 0.0) continue
                val type = types[i]
                val small = ImpactSoundResolver.event(type, sounds[i].small)
                val large = ImpactSoundResolver.event(type, sounds[i].large)
                val at = level.toWorldCoordinates(Vector3d(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5))
                val group = merged.firstOrNull {
                    it.small == small && it.large == large && it.volume == type.volume && it.position.distanceSquared(at) < MERGE * MERGE
                }
                if (group == null) {
                    merged.add(Merged(small, large, type.volume, at, share, pitch, impulse))
                } else {
                    val total = group.energy + share
                    group.position.mul(group.energy / total).fma(share / total, at)
                    group.pitch = (group.pitch * group.energy + pitch * share) / total
                    group.energy = total
                    group.impulse = maxOf(group.impulse, impulse)
                }
            }
        }
        hits.addAll(others)
        lastSound.values.removeIf { now - it >= COOLDOWN_TICKS }
        for (group in merged) play(level, group)
    }

    /** The first block found on [side], if it has one. */
    private fun block(level: ServerLevel, side: Side): BlockPos? {
        // A body that is neither a ship nor the ground, such as a physics entity, has no blocks to sound
        if (!side.ship && side.id != level.shipObjectWorld.dimensionToGroundBodyIdImmutable[level.dimensionId]) return null
        val points = side.points ?: return null
        val pos = BlockPos.MutableBlockPos()
        // A contact on a block's edge or corner rounds as easily into the empty cell beside it
        for (i in 0 until points.size / 3 * 8) {
            val p = i / 8 * 3
            pos.set(Mth.floor(points[p] + EDGE * ((i and 1) * 2 - 1)), Mth.floor(points[p + 1] + EDGE * ((i shr 1 and 1) * 2 - 1)),
                Mth.floor(points[p + 2] + EDGE * ((i shr 2 and 1) * 2 - 1)))
            if (!level.hasChunkAt(pos)) continue
            if (!level.getBlockState(pos).isAir) return pos.immutable()
        }
        return null
    }

    /** The small sound, or from [PLACE_FROM] the large sound, of a [group]'s blocks. */
    private fun play(level: ServerLevel, group: Merged) {
        val volume = group.volume * sqrt(group.energy / FULL_ENERGY).toFloat()
        if (volume < FAINTEST) return
        val sound = PacketCollisionSound((if (group.impulse >= PLACE_FROM) group.large else group.small).location.toString(),
            group.position.x, group.position.y, group.position.z, volume,
            // The block's own pitch is for footsteps (metal's is 1.5)
            Mth.clamp(group.pitch.toFloat() + (level.random.nextFloat() - 0.5f) * 0.1f, LOWEST_PITCH, HIGHEST_PITCH))
        // As far as vanilla sends a sound of this volume
        val range = 16.0 * maxOf(1f, volume)
        for (player in level.players()) {
            if (player.distanceToSqr(sound.x, sound.y, sound.z) < range * range) VsMessages.COLLISION_SOUND.sendToClient(player.playerWrapper, sound)
        }
    }

    /** Plays a collision [sound] from the server on this client, by this player's own settings. */
    fun hear(sound: PacketCollisionSound) {
        val settings = VSGameConfig.CLIENT.SoundEffect
        if (!settings.collisionSounds) return
        val event = BuiltInRegistries.SOUND_EVENT.get(ResourceLocation(sound.sound)) ?: return
        Minecraft.getInstance().level?.playLocalSound(sound.x, sound.y, sound.z, event, SoundSource.BLOCKS,
            sound.volume * settings.collisionSoundVolume.toFloat(), sound.pitch, false)
    }
}
