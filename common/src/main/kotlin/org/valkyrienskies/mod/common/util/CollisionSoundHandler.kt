package org.valkyrienskies.mod.common.util

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.NoteBlock
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.WallSkullBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument
import net.minecraft.world.level.gameevent.GameEvent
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
import org.valkyrienskies.mod.client.audio.CollisionSoundInstance
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.config.ImpactSoundResolver
import org.valkyrienskies.mod.common.config.MassDatapackResolver
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.networking.PacketCollisionSound
import org.valkyrienskies.mod.common.networking.VsMessages
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.toWorldCoordinates
import org.valkyrienskies.mod.common.vsPipeline
import org.valkyrienskies.mod.util.logger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

object CollisionSoundHandler {
    // Energy (J) an impact gives to sound at volume 1, about a 20 t ship landing flat at 6 m/s.
    // A sound's volume is the square root of its energy divided by this.
    private const val FULL_ENERGY = 3.2e5
    private const val FAINTEST_VOLUME = 0.03
    // Distance (blocks) at which a sound of volume 1 or less fades to silence
    private const val FADE_DISTANCE = 16f
    // A sound above volume 1 fades out at FADE_DISTANCE times its volume to this power
    private const val CARRY_POWER = 1.5f
    // An impact of this mass (kg) at this speed (m/s) plays at normal pitch.
    // Heavier impacts play lower and faster ones higher, as a Hertz contact lasts about (m^2 / v)^(1/5).
    private const val PITCH_MASS = 2.1e4
    private const val PITCH_SPEED = 6.0
    private const val PITCH_VARIATION = 0.1f
    // Without a datapack pitch range, pitch stays between these, as a sample sounds distorted outside the range.
    private const val LOWEST_PITCH = 0.75f
    private const val HIGHEST_PITCH = 1.4f
    private const val COOLDOWN_TICKS = 5
    // Depths (blocks) into each body at which to look for its block.
    // The first is within a carpet's thickness.
    private val DEPTHS = doubleArrayOf(0.03, 0.1, 0.3)
    // Distances (blocks) sideways from the contact point at which to look for both bodies' blocks.
    // The point often sits on a block's corner, and against terrain up to half a block outside the ship.
    private val REACHES = doubleArrayOf(0.05, 0.3, 0.55)
    // Directions along the contact surface to search in, diagonals first
    private val DIRECTIONS = listOf<Vector2dc>(Vector2d(1.0, 1.0), Vector2d(1.0, -1.0), Vector2d(-1.0, 1.0), Vector2d(-1.0, -1.0),
        Vector2d(1.0, 0.0), Vector2d(-1.0, 0.0), Vector2d(0.0, 1.0), Vector2d(0.0, -1.0))
    // Distance (blocks) within which one tick's impacts with the same sounds play as one.
    // A crash of many ships then sounds as one great impact and takes few of the client's sound channels.
    private const val MERGE_DISTANCE = 4.0
    // The least share of an impact's energy a side plays with, so a heavy block cannot drown out a light one
    private const val LEAST_SHARE = 0.25

    /**
     * The body [id] in an impact.
     * [toShip] is null for a body with no blocks to play a sound for, such as a physics entity.
     */
    private class Side(val id: ShipId, val toShip: Matrix4dc?) {
        /** The first partial block whose space, but not whose shape, the search reached. */
        var near: BlockPos? = null
    }

    /** Bodies meeting at [approach] (m/s), pushed apart by [impulse] (Ns), bounce included. */
    private class Hit(val a: Side, val b: Side, val point: Vector3dc, val normal: Vector3dc,
        val approach: Double, val impulse: Double) {
        val strength = impulse * approach
    }

    private class Sounded(val time: Long, val strength: Double)

    /**
     * One tick's impacts near each other on blocks with the same sounds.
     * Their [energy] adds up, as for unrelated sounds.
     * [position] and [pitch] are energy-weighted, and the largest [impulse] picks the sound.
     */
    private class Merged(val type: SoundType, val sounds: ImpactSoundResolver.Sounds,
        val state: BlockState, val position: Vector3d, var energy: Double, var pitch: Double, var impulse: Double)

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
                logger.debug("No collision sounds from $engine", e)
            }
            return null
        }

        fun close() {
            subscription?.close()
        }
    }

    private val hits = ConcurrentHashMap<DimensionId, ConcurrentLinkedQueue<Hit>>()
    private val lastSound = HashMap<Pair<ShipId, ShipId>, Sounded>()
    private val feeds = ConcurrentHashMap<PhysLevel, Feed>()
    private val logger by logger()

    /** A block's sound type, which Forge replaces with a lookup at the block's position. */
    var soundTypeAt: (BlockState, ServerLevel, BlockPos) -> SoundType = { state, _, _ -> state.soundType }

    @OptIn(VsBeta::class)
    fun init(core: VsCoreApi) {
        core.physTickEvent.on { event -> readCollisions(event.world) }
        // vs-core only publishes collision frames while something listens for collisions
        core.collisionStartEvent.on { }
        // Ship ids and game times start again in the next world
        VSGameEvents.serverStopped.on { _, _ ->
            hits.clear()
            lastSound.clear()
            feeds.clear()
        }
    }

    private fun readCollisions(level: PhysLevel) {
        if (!VSGameConfig.SERVER.ShipCollisionSounds.enabled) {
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
        // Skips impacts too faint to hear at the loudest datapack `loudness`.
        // A scrape has no closing speed, so it stops here.
        if (0.5 * impulse * approach * ImpactSoundResolver.loudest < FAINTEST_VOLUME * FAINTEST_VOLUME * FULL_ENERGY) return
        hits.computeIfAbsent(level.dimension) { ConcurrentLinkedQueue() }.offer(
            Hit(side(level, collision.body0, collision.segment0), side(level, collision.body1, collision.segment1),
                collision.point, collision.normal, approach, impulse))
    }

    private fun side(level: PhysLevel, id: ShipId, segment: Int) =
        Side(id, if (segment == 0) level.getShipById(id)?.transform?.toModel else null)

    fun tick(level: ServerLevel) {
        if (!VSGameConfig.SERVER.ShipCollisionSounds.enabled) return
        val queue = hits[level.dimensionId] ?: return
        val now = level.gameTime
        val merged = ArrayList<Merged>()
        // Hardest first, as within its cooldown a pair only plays again for a harder hit
        val pending = generateSequence(queue::poll).sortedByDescending { it.strength }
        for (hit in pending) {
            // Per pair, so a ship many others land on plays a sound for each of them
            val pair = minOf(hit.a.id, hit.b.id) to maxOf(hit.a.id, hit.b.id)
            if (lastSound[pair]?.let { now - it.time < COOLDOWN_TICKS && hit.strength <= it.strength } == true) continue
            val struck = struckBlocks(level, hit)
            val states = struck.map(level::getBlockState)
            val types = struck.mapIndexed { i, pos -> soundTypeAt(states[i], level, pos) }
            // The pair bounces with its blocks' average elasticity, so a perfectly elastic block still loses energy
            val restitution = if (states.isEmpty()) 0.0 else states.map {
                MassDatapackResolver.getBlockStateElasticity(it) ?: VSGameConfig.SERVER.defaultBlockElasticity
            }.average().coerceAtMost(1.0)
            // Kinetic energy the bounce does not give back
            val energy = 0.5 * hit.impulse * hit.approach * (1.0 - restitution)
            val mass = hit.impulse / (1.0 + restitution) / hit.approach
            val pitch = (hit.approach / PITCH_SPEED).pow(0.2) * (mass / PITCH_MASS).pow(-0.4)
            // Each side gets energy in proportion to its density, as the denser side rings louder
            val densities = states.map { BlockStateInfo.get(it)?.first ?: 0.0 }
            val density = densities.sum()
            if (density <= 0.0) continue
            val sounds = struck.indices.map { i ->
                val own = ImpactSoundResolver.sounds(states[i], types[i])
                val note = states.getOrNull(1 - i)?.let { other -> note(level, states[i], other, struck[1 - i]) }
                if (note == null) own else own.copy(small = note, medium = null, large = note)
            }
            val shares = struck.indices.map {
                energy * maxOf(densities[it] / density, LEAST_SHARE) * sounds[it].loudness
            }
            // An inaudible hit does not start the pair's cooldown
            if (struck.indices.none { types[it].volume * sqrt(shares[it] / FULL_ENERGY) >= FAINTEST_VOLUME }) continue
            lastSound[pair] = Sounded(now, hit.strength)
            for ((i, pos) in struck.withIndex()) {
                val share = shares[i]
                if (share <= 0.0) continue
                val type = types[i]
                val at = level.toWorldCoordinates(Vector3d(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5))
                val group = merged.firstOrNull {
                    soundsAlike(it.type, type) && it.sounds == sounds[i] &&
                        it.position.distanceSquared(at) < MERGE_DISTANCE * MERGE_DISTANCE
                }
                if (group == null) {
                    merged.add(Merged(type, sounds[i], states[i], at, share, pitch, hit.impulse))
                } else {
                    val total = group.energy + share
                    group.position.mul(group.energy / total).fma(share / total, at)
                    group.pitch = (group.pitch * group.energy + pitch * share) / total
                    group.energy = total
                    group.impulse = maxOf(group.impulse, hit.impulse)
                }
            }
        }
        lastSound.values.removeIf { now - it.time >= COOLDOWN_TICKS }
        for (group in merged) play(level, group)
    }

    // Mods may make a new sound type each time one is asked for
    private fun soundsAlike(a: SoundType, b: SoundType) = a === b ||
        a.volume == b.volume && a.fallSound == b.fallSound && a.placeSound == b.placeSound &&
        a.stepSound == b.stepSound && a.hitSound == b.hitSound && a.breakSound == b.breakSound

    /** The note [state] would play with the block [other] at [otherPos] under it, or on it if that is a head. */
    private fun note(level: ServerLevel, state: BlockState, other: BlockState, otherPos: BlockPos): ImpactSoundResolver.Sound? {
        if (state.block !is NoteBlock) return null
        // Only standing heads have an instrument
        val standing = if (other.block is WallSkullBlock) Block.byItem(other.block.asItem()).defaultBlockState() else other
        val struck = standing.instrument()
        val custom = if (struck.hasCustomSound()) (level.getBlockEntity(otherPos) as? SkullBlockEntity)?.noteBlockSound else null
        // A player head has no sound unless it was given one
        val instrument = if (struck.hasCustomSound() && custom == null) NoteBlockInstrument.HARP else struck
        val sound = custom ?: instrument.soundEvent.value().location
        val pitch = if (instrument.isTunable) NoteBlock.getPitchFromNote(state.getValue(NoteBlock.NOTE)).toDouble() else 1.0
        return ImpactSoundResolver.Sound(sound.toString(), pitch..pitch)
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

    private fun play(level: ServerLevel, group: Merged) {
        val volume = group.type.volume * sqrt(group.energy / FULL_ENERGY).toFloat()
        if (volume < FAINTEST_VOLUME) return
        level.gameEvent(GameEvent.HIT_GROUND, group.position.toMinecraft(), GameEvent.Context.of(group.state))
        val played = group.sounds.at(group.impulse)
        val event = ImpactSoundResolver.event(group.type, played.name)
        val sound = PacketCollisionSound(event.toString(), group.position, volume,
            pitch(group.pitch, played.pitch, level.random), fadeDistance(volume, played.attenuation))
        val range = sound.distance.toDouble()
        for (player in level.players()) {
            if (player.position().toJOML().distanceSquared(sound.position) < range * range) {
                VsMessages.COLLISION_SOUND.sendToClient(player.playerWrapper, sound)
            }
        }
    }

    /** The block's own pitch is for footsteps (metal's is 1.5), so it is not used. */
    private fun pitch(pitch: Double, range: ClosedFloatingPointRange<Double>?, random: RandomSource): Float {
        val variation = (random.nextFloat() - 0.5f) * PITCH_VARIATION
        if (range == null) return Mth.clamp(pitch.toFloat() + variation, LOWEST_PITCH, HIGHEST_PITCH)
        // The range spans an octave either side of the pitch an impact of PITCH_MASS at PITCH_SPEED has
        val share = Mth.clamp((log2(pitch) + 1.0) / 2.0, 0.0, 1.0)
        return (Mth.lerp(share, range.start, range.endInclusive) + variation).coerceIn(range).toFloat()
    }

    private fun fadeDistance(volume: Float, range: ClosedFloatingPointRange<Double>?): Int {
        if (range == null) return (FADE_DISTANCE * volume.coerceAtLeast(1f).pow(CARRY_POWER)).toInt()
        return Mth.lerp(volume.coerceAtMost(1f).toDouble(), range.start, range.endInclusive).toInt()
    }

    fun hear(sound: PacketCollisionSound) {
        val settings = VSGameConfig.CLIENT.SoundEffect
        if (!settings.collisionSounds) return
        // Not looked up, as resource packs can add sounds that are not registered
        val event = SoundEvent.createVariableRangeEvent(ResourceLocation(sound.sound))
        val volume = sound.volume * settings.collisionSoundVolume.toFloat()
        Minecraft.getInstance().soundManager.play(
            CollisionSoundInstance(event, volume.coerceAtMost(1f), sound.pitch, sound.position, sound.distance))
    }
}
