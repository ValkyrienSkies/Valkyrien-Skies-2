package org.valkyrienskies.mod.common.config

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener
import net.minecraft.sounds.SoundEvent
import net.minecraft.tags.TagKey
import net.minecraft.util.profiling.ProfilerFiller
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockState
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.util.logger

/**
 * The sounds of ships' hard impacts on each block, from `vs_impact` datapack entries:
 * `{"block", "tag", or "sound_family", "priority", "small", "large", "loudness"}`.
 * `sound_family` names a block and matches every block with the same sound type.
 * `small` and `large` are a slot of the block's own sounds (`fall`, `place`, `step`, `hit`, `break`) or a sound event id.
 * Without entries a block uses its fall for small, and place for large.
 */
object ImpactSoundResolver {
    class Sounds(val small: String, val large: String, val loudness: Double)

    private class Entry(val block: ResourceLocation?, val tag: TagKey<Block>?, val family: SoundType?, val priority: Int,
        val small: String?, val large: String?, val loudness: Double?) {
        val specificity = if (block != null) 2 else if (tag != null) 1 else 0
    }

    private var entries = listOf<Entry>()
    private val resolved = java.util.concurrent.ConcurrentHashMap<Pair<BlockState, SoundType>, Sounds>()

    /** The largest loudness any entry gives, and at least 1. */
    @Volatile
    var loudest = 1.0
        private set
    private val logger by logger()

    init {
        VSGameEvents.tagsAreLoaded.on { _, _ -> resolved.clear() }
    }

    val loader get() = Loader()

    /** The sounds of [state], whose sound type where it stands is [type]. */
    fun sounds(state: BlockState, type: SoundType): Sounds = resolved.getOrPut(state to type) {
        val id = BuiltInRegistries.BLOCK.getKey(state.block)
        val matching = entries.filter { it.block == id || it.tag != null && state.`is`(it.tag) || it.family === type }
            .sortedWith(compareByDescending<Entry> { it.priority }.thenByDescending { it.specificity })
        Sounds(matching.firstNotNullOfOrNull { it.small } ?: "fall", matching.firstNotNullOfOrNull { it.large } ?: "place",
            matching.firstNotNullOfOrNull { it.loudness } ?: 1.0)
    }

    private val SLOTS = setOf("fall", "place", "step", "hit", "break")

    /** The sound [name] means for a block of [type]: one of its slots, or the sound event of that id. */
    fun event(type: SoundType, name: String): SoundEvent = when (name) {
        "fall" -> type.fallSound
        "place" -> type.placeSound
        "step" -> type.stepSound
        "hit" -> type.hitSound
        "break" -> type.breakSound
        else -> BuiltInRegistries.SOUND_EVENT.get(ResourceLocation(name)) ?: type.fallSound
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
            for (key in listOf("small", "large")) json[key]?.asString?.let {
                require(it in SLOTS || BuiltInRegistries.SOUND_EVENT.containsKey(ResourceLocation(it))) { "No sound $it" }
            }
            return Entry(block, tag, family, json["priority"]?.asInt ?: MassDatapackResolver.decideDefaultPriority(origin),
                json["small"]?.asString, json["large"]?.asString, json["loudness"]?.asDouble)
        }
    }
}
