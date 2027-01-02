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
import net.minecraft.world.level.block.WallSkullBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument
import net.minecraft.world.level.gameevent.GameEvent
import org.joml.Vector3d
import org.valkyrienskies.mod.client.audio.CollisionSoundInstance
import org.valkyrienskies.mod.common.config.ImpactSoundResolver
import org.valkyrienskies.mod.common.config.ImpactSoundResolver.SoundFamily
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.networking.PacketCollisionSound
import org.valkyrienskies.mod.common.networking.VsMessages
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.toWorldCoordinates
import org.valkyrienskies.mod.common.util.CollisionEffectHandler.Impact
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

internal object CollisionSoundHandler : CollisionEffect {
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
    // Distance (blocks) within which one tick's impacts with the same sounds play as one.
    // A crash of many ships then sounds as one great impact and takes few of the client's sound channels.
    private const val MERGE_DISTANCE = 4.0
    // The least share of an impact's energy a side plays with, so a heavy block cannot drown out a light one
    private const val LEAST_SHARE = 0.25

    /**
     * One tick's impacts near each other on blocks with the same sounds.
     * Their [energy] adds up, as for unrelated sounds.
     * [position] and [pitch] are energy-weighted, and the largest [impulse] picks the sound.
     */
    private class Merged(val family: SoundFamily, val sounds: ImpactSoundResolver.Sounds,
        val state: BlockState, val position: Vector3d, var energy: Double, var pitch: Double, var impulse: Double)

    private val merged = ArrayList<Merged>()

    override val enabled get() = VSGameConfig.SERVER.ShipCollisionSounds.enabled

    /** Whether an impact of [energy] (J) can be heard at the loudest datapack `loudness`. */
    override fun wants(energy: Double) =
        energy * ImpactSoundResolver.loudest >= FAINTEST_VOLUME * FAINTEST_VOLUME * FULL_ENERGY

    override fun onImpact(level: ServerLevel, impact: Impact): Boolean {
        val hit = impact.hit
        val struck = impact.struck
        val states = impact.states
        val families = struck.mapIndexed { i, pos ->
            SoundFamily(ImpactSoundResolver.soundTypeAt(states[i], level, pos))
        }
        val mass = hit.impulse / (1.0 + impact.restitution) / hit.approach
        val pitch = (hit.approach / PITCH_SPEED).pow(0.2) * (mass / PITCH_MASS).pow(-0.4)
        val sounds = struck.indices.map { i ->
            val own = ImpactSoundResolver.sounds(states[i], families[i])
            val note = states.getOrNull(1 - i)?.let { other -> note(level, states[i], other, struck[1 - i]) }
            if (note == null) own else own.copy(list = listOf(note))
        }
        // Each side gets energy in proportion to its density, as the denser side rings louder
        val density = impact.densities.sum()
        val shares = struck.indices.map {
            impact.energy * maxOf(impact.densities[it] / density, LEAST_SHARE) * sounds[it].loudness
        }
        if (struck.indices.none { families[it].volume * sqrt(shares[it] / FULL_ENERGY) >= FAINTEST_VOLUME }) {
            return false
        }
        for ((i, pos) in struck.withIndex()) {
            val share = shares[i]
            if (share <= 0.0) continue
            val family = families[i]
            val at = level.toWorldCoordinates(Vector3d(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5))
            val group = merged.firstOrNull {
                it.family == family && it.sounds == sounds[i] &&
                    it.position.distanceSquared(at) < MERGE_DISTANCE * MERGE_DISTANCE
            }
            if (group == null) {
                merged.add(Merged(family, sounds[i], states[i], at, share, pitch, hit.impulse))
            } else {
                val total = group.energy + share
                group.position.mul(group.energy / total).fma(share / total, at)
                group.pitch = (group.pitch * group.energy + pitch * share) / total
                group.energy = total
                group.impulse = maxOf(group.impulse, hit.impulse)
            }
        }
        return true
    }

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
        return ImpactSoundResolver.Sound(sound.toString(), pitch = pitch..pitch)
    }

    override fun finish(level: ServerLevel) {
        for (group in merged) play(level, group)
        merged.clear()
    }

    private fun play(level: ServerLevel, group: Merged) {
        val volume = group.family.volume * sqrt(group.energy / FULL_ENERGY).toFloat()
        if (volume < FAINTEST_VOLUME) return
        level.gameEvent(GameEvent.HIT_GROUND, group.position.toMinecraft(), GameEvent.Context.of(group.state))
        val played = group.sounds.at(group.impulse)
        val event = ImpactSoundResolver.event(group.family, played.name)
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
