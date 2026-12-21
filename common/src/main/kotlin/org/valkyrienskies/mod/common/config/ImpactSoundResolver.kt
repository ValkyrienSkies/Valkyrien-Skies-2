package org.valkyrienskies.mod.common.config

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener
import net.minecraft.tags.TagKey
import net.minecraft.util.profiling.ProfilerFiller
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockState
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.util.logger
import java.util.concurrent.ConcurrentHashMap

/**
 * The sounds of ships' hard impacts on each block, from `vs_impact` datapack entries.
 * An entry applies to every block that matches any of its `block`, `tag`, or `sound_family`.
 * It can also have `priority`, `small`, `medium`, `large`, `medium_impulse`, `large_impulse`, and `loudness`.
 * `sound_family` names a sample block and matches every block with the same sound type.
 * `small`, `medium`, and `large` each name a sound event or a slot of the block's own sounds.
 * The slots are `fall`, `place`, `step`, `hit`, and `break`.
 * Each can also be `{"sound", "pitch", "attenuation"}`.
 * `sound_id` in place of `sound` allows a sound that only a resource pack adds.
 * `pitch` is the `[lowest, highest]` pitch it plays at, from the heaviest impact to the lightest.
 * `attenuation` is the `[nearest, farthest]` distance in blocks it fades out at, from the faintest impact to one at full volume.
 * `large_impulse` is the impulse in Ns from which `large` plays, 64000 by default.
 * `medium` plays from `medium_impulse` up to `large_impulse` if `medium` and `medium_impulse` are both set.
 * Large impulse must be higher than medium impulse must be higher than small impulse.
 * `loudness` multiplies the energy the block sounds with, so 4 doubles its volume.
 * A note block that hits another block plays its note instead of `small`, `medium`, and `large`.
 * Without entries a block uses its fall sound for small and its place sound for large.
 */
object ImpactSoundResolver {
    private const val MIN_PITCH = 0.5
    private const val MAX_PITCH = 2.0
    private const val MIN_ATTENUATION = 1.0
    private const val MAX_ATTENUATION = 4096.0
    private const val LARGE_IMPULSE = 6.4e4

    data class Sound(val name: String, val pitch: ClosedFloatingPointRange<Double>? = null,
        val attenuation: ClosedFloatingPointRange<Double>? = null)

    data class Sounds(val small: Sound, val large: Sound, val loudness: Double, val largeImpulse: Double,
        val medium: Sound? = null, val mediumImpulse: Double? = null) {
        /** The sound an impact of [impulse] Ns plays. */
        fun at(impulse: Double): Sound = when {
            impulse >= largeImpulse -> large
            medium != null && mediumImpulse != null && impulse >= mediumImpulse -> medium
            else -> small
        }
    }

    private class Entry(val block: ResourceLocation?, val tag: TagKey<Block>?, val family: SoundType?, val priority: Int,
        val small: Sound?, val medium: Sound?, val large: Sound?, val loudness: Double?, val mediumImpulse: Double?,
        val largeImpulse: Double?) {
        val specificity = if (block != null) 2 else if (tag != null) 1 else 0
    }

    private var entries = listOf<Entry>()
    private val resolved = ConcurrentHashMap<Pair<BlockState, SoundType>, Sounds>()

    /** The largest loudness any entry gives, and at least 1. */
    @Volatile
    var loudest = 1.0
        private set

    private val logger by logger()

    init {
        VSGameEvents.tagsAreLoaded.on { _, _ -> resolved.clear() }
    }

    val loader get() = Loader()

    fun sounds(state: BlockState, type: SoundType): Sounds = resolved.getOrPut(state to type) {
        val id = BuiltInRegistries.BLOCK.getKey(state.block)
        val matching = entries.filter { it.block == id || it.tag != null && state.`is`(it.tag) || it.family === type }
            .sortedWith(compareByDescending<Entry> { it.priority }.thenByDescending { it.specificity })
        Sounds(matching.firstNotNullOfOrNull { it.small } ?: Sound("fall"),
            matching.firstNotNullOfOrNull { it.large } ?: Sound("place"),
            matching.firstNotNullOfOrNull { it.loudness } ?: 1.0,
            matching.firstNotNullOfOrNull { it.largeImpulse } ?: LARGE_IMPULSE,
            matching.firstNotNullOfOrNull { it.medium }, matching.firstNotNullOfOrNull { it.mediumImpulse })
    }

    private val SLOTS = setOf("fall", "place", "step", "hit", "break")

    fun event(type: SoundType, name: String): ResourceLocation = when (name) {
        "fall" -> type.fallSound.location
        "place" -> type.placeSound.location
        "step" -> type.stepSound.location
        "hit" -> type.hitSound.location
        "break" -> type.breakSound.location
        else -> ResourceLocation(name)
    }

    class Loader : SimpleJsonResourceReloadListener(Gson(), "vs_impact") {
        override fun apply(objects: MutableMap<ResourceLocation, JsonElement>, manager: ResourceManager, profiler: ProfilerFiller) {
            val loaded = ArrayList<Entry>()
            objects.forEach { (location, element) ->
                try {
                    (if (element.isJsonArray) element.asJsonArray.map { it.asJsonObject } else listOf(element.asJsonObject))
                        .forEach { loaded.add(parse(it, location)) }
                } catch (e: Exception) {
                    logger.error("Bad vs_impact entry in $location", e)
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
                    .defaultBlockState().soundType
            }
            require(tag != null || block != null || family != null) { "No block, tag or sound family" }
            return Entry(block, tag, family, json["priority"]?.asInt ?: MassDatapackResolver.decideDefaultPriority(origin),
                json["small"]?.let(::sound), json["medium"]?.let(::sound), json["large"]?.let(::sound),
                json["loudness"]?.asDouble, impulse(json, "medium_impulse"), impulse(json, "large_impulse"))
        }

        private fun impulse(json: JsonObject, key: String) =
            json[key]?.asDouble?.also { require(it >= 0.0) { "$key must not be negative" } }

        private fun sound(json: JsonElement): Sound {
            if (json !is JsonObject) return Sound(known(json.asString))
            val name = json["sound_id"]?.let { ResourceLocation(it.asString).toString() } ?: known(json["sound"].asString)
            return Sound(name, range(json, "pitch", MIN_PITCH, MAX_PITCH),
                range(json, "attenuation", MIN_ATTENUATION, MAX_ATTENUATION))
        }

        private fun known(name: String): String {
            require(name in SLOTS || BuiltInRegistries.SOUND_EVENT.containsKey(ResourceLocation(name))) { "No sound $name" }
            return name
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
