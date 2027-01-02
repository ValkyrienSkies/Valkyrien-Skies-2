package org.valkyrienskies.mod.common.config

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener
import net.minecraft.tags.TagKey
import net.minecraft.util.profiling.ProfilerFiller
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.NoteBlock
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.WallSkullBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.util.logger
import java.util.concurrent.ConcurrentHashMap

/**
 * The sounds of ships' hard impacts on each block, from `vs_impact_sounds` datapack entries.
 * An entry applies to every block that matches any of its `block`, `tag`, or `sound_family`.
 * It can also have `priority`, `sounds`, and `loudness`.
 * `sound_family` names a sample block and matches every block with the same sound type.
 * `sounds` is a list of `{"sound", "from", "pitch", "attenuation"}`.
 * Each plays from its `from` impulse in N·s up to the next one's.
 * The lowest `from` must be 0, which is its default.
 * `sound` is a sound event id or a slot of the block's own sounds.
 * The slots are `fall`, `place`, `step`, `hit`, and `break`.
 * An unregistered id is logged as a warning, as only a resource pack can add it.
 * `pitch` is the `[lowest, highest]` pitch it plays at, from the heaviest impact to the lightest.
 * `attenuation` is the `[nearest, farthest]` distance in blocks it fades out at, from the faintest impact to one at full volume.
 * `loudness` multiplies the energy the block sounds with, so 4 doubles its volume.
 * The highest-priority entry that has `sounds` gives a block its whole list, and likewise for `loudness`.
 * A note block that hits another block plays its note instead.
 * Without `sounds` a block plays its fall sound, and its place sound from 64000 N·s.
 */
object ImpactSoundResolver {
    private const val MIN_PITCH = 0.5
    private const val MAX_PITCH = 2.0
    private const val MIN_ATTENUATION = 1.0
    private const val MAX_ATTENUATION = 4096.0
    // Impulse (N·s) from which a block without `sounds` plays its place sound
    private const val PLACE_FROM = 6.4e4
    private val DEFAULT_SOUNDS = listOf(Sound("fall"), Sound("place", from = PLACE_FROM))

    data class Sound(val name: String, val from: Double = 0.0, val pitch: ClosedFloatingPointRange<Double>? = null,
        val attenuation: ClosedFloatingPointRange<Double>? = null)

    /** [list] is in rising order of [Sound.from], starting at 0. */
    data class Sounds(val list: List<Sound>, val loudness: Double) {
        /** The sound an impact of [impulse] N·s plays. */
        fun at(impulse: Double): Sound = list.last { impulse >= it.from }
    }

    /** What a [SoundType] plays, compared instead of the type as mods may make a new one each time one is asked for. */
    data class SoundFamily(val volume: Float, val fall: ResourceLocation, val place: ResourceLocation,
        val step: ResourceLocation, val hit: ResourceLocation, val breaking: ResourceLocation) {
        constructor(type: SoundType) : this(type.volume, type.fallSound.location, type.placeSound.location,
            type.stepSound.location, type.hitSound.location, type.breakSound.location)
    }

    private class Entry(val block: ResourceLocation?, val tag: TagKey<Block>?, val family: SoundFamily?,
        val priority: Int, val sounds: List<Sound>?, val loudness: Double?) {
        val specificity = if (block != null) 2 else if (tag != null) 1 else 0
    }

    private var entries = listOf<Entry>()
    private val resolved = ConcurrentHashMap<Pair<BlockState, SoundFamily>, Sounds>()

    /** The largest loudness any entry gives, and at least 1. */
    @Volatile
    var loudest = 1.0
        private set

    private val logger by logger()

    init {
        VSGameEvents.tagsAreLoaded.on { _, _ -> resolved.clear() }
    }

    val loader get() = Loader()

    /** A block's sound type, which Forge replaces with a lookup at the block's position. */
    var soundTypeAt: (BlockState, ServerLevel, BlockPos) -> SoundType = { state, _, _ -> state.soundType }

    fun sounds(state: BlockState, family: SoundFamily): Sounds = resolved.getOrPut(state to family) {
        val id = BuiltInRegistries.BLOCK.getKey(state.block)
        val matching = entries.filter { it.block == id || it.tag != null && state.`is`(it.tag) || it.family == family }
            .sortedWith(compareByDescending<Entry> { it.priority }.thenByDescending { it.specificity })
        Sounds(matching.firstNotNullOfOrNull { it.sounds } ?: DEFAULT_SOUNDS,
            matching.firstNotNullOfOrNull { it.loudness } ?: 1.0)
    }

    /** The note [state] would play with the block [other] at [otherPos] under it, or on it if that is a head. */
    internal fun note(level: ServerLevel, state: BlockState, other: BlockState, otherPos: BlockPos): Sound? {
        if (state.block !is NoteBlock) return null
        // Only standing heads have an instrument
        val standing = if (other.block is WallSkullBlock) Block.byItem(other.block.asItem()).defaultBlockState() else other
        val struck = standing.instrument()
        val custom = if (struck.hasCustomSound()) (level.getBlockEntity(otherPos) as? SkullBlockEntity)?.noteBlockSound else null
        // A player head has no sound unless it was given one
        val instrument = if (struck.hasCustomSound() && custom == null) NoteBlockInstrument.HARP else struck
        val sound = custom ?: instrument.soundEvent.value().location
        val pitch = if (instrument.isTunable) NoteBlock.getPitchFromNote(state.getValue(NoteBlock.NOTE)).toDouble() else 1.0
        return Sound(sound.toString(), pitch = pitch..pitch)
    }

    private val SLOTS = setOf("fall", "place", "step", "hit", "break")

    fun event(family: SoundFamily, name: String): ResourceLocation = when (name) {
        "fall" -> family.fall
        "place" -> family.place
        "step" -> family.step
        "hit" -> family.hit
        "break" -> family.breaking
        else -> ResourceLocation(name)
    }

    class Loader : SimpleJsonResourceReloadListener(Gson(), "vs_impact_sounds") {
        override fun apply(objects: MutableMap<ResourceLocation, JsonElement>, manager: ResourceManager, profiler: ProfilerFiller) {
            val loaded = ArrayList<Entry>()
            objects.forEach { (location, element) ->
                try {
                    (if (element.isJsonArray) element.asJsonArray.map { it.asJsonObject } else listOf(element.asJsonObject))
                        .forEach { loaded.add(parse(it, location)) }
                } catch (e: Exception) {
                    logger.error("Bad vs_impact_sounds entry in $location", e)
                }
            }
            entries = loaded
            loudest = maxOf(1.0, loaded.maxOfOrNull { it.loudness ?: 1.0 } ?: 1.0)
            resolved.clear()
        }

        private fun parse(json: JsonObject, origin: ResourceLocation): Entry {
            val tag = json["tag"]?.asString?.let { TagKey.create(Registries.BLOCK, ResourceLocation(it)) }
            val block = json["block"]?.asString?.let(::ResourceLocation)
            val family = json["sound_family"]?.asString?.let { name ->
                BuiltInRegistries.BLOCK.getOptional(ResourceLocation(name)).orElseThrow { IllegalArgumentException("No block $name") }
                    .defaultBlockState().soundType.let(::SoundFamily)
            }
            require(tag != null || block != null || family != null) { "No block, tag or sound family" }
            return Entry(block, tag, family, json["priority"]?.asInt ?: MassDatapackResolver.decideDefaultPriority(origin),
                json["sounds"]?.asJsonArray?.let { sounds(it, origin) }, json["loudness"]?.asDouble)
        }

        private fun sounds(json: JsonArray, origin: ResourceLocation): List<Sound> {
            val list = json.map { sound(it.asJsonObject, origin) }.sortedBy { it.from }
            require(list.isNotEmpty() && list[0].from == 0.0) { "The lowest from in sounds must be 0" }
            require(list.zipWithNext().all { (a, b) -> a.from < b.from }) { "Two sounds have the same from" }
            return list
        }

        private fun sound(json: JsonObject, origin: ResourceLocation): Sound {
            val name = json["sound"].asString
            if (name !in SLOTS && !BuiltInRegistries.SOUND_EVENT.containsKey(ResourceLocation(name))) {
                logger.warn("Sound $name in $origin is not registered, " +
                    "so only players whose resource packs add it will hear it")
            }
            val from = json["from"]?.asDouble ?: 0.0
            return Sound(name, from, range(json, "pitch", MIN_PITCH, MAX_PITCH),
                range(json, "attenuation", MIN_ATTENUATION, MAX_ATTENUATION))
        }

        private fun range(
            json: JsonObject, key: String, lowest: Double, highest: Double
        ): ClosedFloatingPointRange<Double>? {
            val ends = json[key]?.asJsonArray?.map { it.asDouble } ?: return null
            require(ends.size == 2 && lowest <= ends[0] && ends[0] <= ends[1] && ends[1] <= highest) {
                "${key.replaceFirstChar(Char::uppercase)} must be two numbers from $lowest to $highest. " +
                    "The first number must be smaller than or equal to the second."
            }
            return ends[0]..ends[1]
        }
    }
}
