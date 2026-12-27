package org.valkyrienskies.mod.common.config

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.tags.TagKey
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateHolder
import net.minecraft.world.level.material.FlowingFluid
import net.minecraft.world.level.material.FluidState
import org.joml.primitives.AABBi
import org.valkyrienskies.mod.util.logger

internal data class BlockPhysics(
    val mass: Double = VSGameConfig.SERVER.defaultBlockMass,
    val friction: Double = VSGameConfig.SERVER.defaultBlockFriction,
    val elasticity: Double = VSGameConfig.SERVER.defaultBlockElasticity,
    val hardness: Double? = null,
    val noCollision: Boolean = false,
    val fluidBoundary: String? = null,
    val fluidMixingGroup: String? = null,
    val shape: List<AABBi>? = null
)

internal data class FluidPhysics(
    val density: Double? = null,
    val drag: Double? = null,
    val mixingGroup: String? = null
)

internal class PhysicsProperties private constructor(private val rules: List<Rule>) {
    private val blocks = hashMapOf<BlockState, BlockPhysics>()
    private val fluids = hashMapOf<FluidState, FluidPhysics>()

    operator fun get(state: BlockState): BlockPhysics? = blocks[state]
    operator fun get(state: FluidState): FluidPhysics? = fluids[state]

    fun withTags(): PhysicsProperties = resolve(rules, includeTags = true)

    private class Rule(
        val id: ResourceLocation, val tag: Boolean, val fluid: Boolean, val priority: Int,
        val exclude: Set<ResourceLocation>, val selector: Map<String, String>, val properties: JsonObject
    ) {
        fun <T : Any> targets(registry: Registry<T>): List<T> {
            if (!tag) return listOfNotNull(registry.getOptional(id).orElse(null))
            val members = registry.getTag(TagKey.create(registry.key(), id)).orElse(null) ?: return emptyList()
            return members.mapNotNull { it.value().takeUnless { value -> registry.getKey(value) in exclude } }
        }

        fun matches(state: StateHolder<*, *>): Boolean = selector.all { (name, value) ->
            state.values.any { (property, actual) ->
                property.name == name && property.getValue(value).orElse(null) == actual
            }
        }
    }

    private fun addBlocks(rule: Rule) {
        val json = rule.properties
        val mass = json.number("mass")
        val friction = json.number("friction")
        val elasticity = json.number("elasticity")
        val hardness = json.number("hardness", allowNegative = true)
        val noCollision = json["no_collision"]?.asBoolean
        val boundary = json["fluid_boundary"]?.asString
        require(boundary == null || boundary in setOf("shape", "open", "closed"))
        val group = json.mixingGroup()
        val shape = (json["shape"] ?: json["shape_override"])?.let { parseShape(it) }
        val defaults = BlockPhysics()
        val legacy = rule.selector.isEmpty() && shape == null
        for (block in rule.targets(BuiltInRegistries.BLOCK)) {
            for (state in block.stateDefinition.possibleStates) {
                if (!rule.matches(state)) continue
                val base = if (legacy) defaults else blocks[state] ?: defaults
                blocks[state] = BlockPhysics(mass ?: base.mass, friction ?: base.friction, elasticity ?: base.elasticity,
                    hardness ?: base.hardness, noCollision ?: if (shape != null) false else base.noCollision,
                    boundary ?: base.fluidBoundary, group ?: base.fluidMixingGroup, shape ?: base.shape)
            }
        }
    }

    private fun addFluids(rule: Rule) {
        val json = rule.properties
        val density = json.number("density")
        val drag = json.number("drag") ?: json.number("drag_coefficient")
        require(density == null || density > 0.0)
        val group = json.mixingGroup()
        for (fluid in rule.targets(BuiltInRegistries.FLUID)) {
            val forms = if (fluid is FlowingFluid && fluid === fluid.source)
                listOf(fluid, fluid.flowing) else listOf(fluid)
            for (form in forms) {
                for (state in form.stateDefinition.possibleStates) {
                    if (!rule.matches(state)) continue
                    val base = fluids[state]
                    fluids[state] = FluidPhysics(density ?: base?.density, drag ?: base?.drag, group ?: base?.mixingGroup)
                }
            }
        }
    }

    companion object {
        private val logger by logger()
        private val keys = listOf("block", "tag", "block_tag", "fluid", "fluid_tag")

        fun load(objects: Map<ResourceLocation, JsonElement>): PhysicsProperties {
            val rules = mutableListOf<Rule>()
            for ((origin, entry) in objects) {
                for (element in if (entry.isJsonArray) entry.asJsonArray else listOf(entry)) {
                    try {
                        val json = element.asJsonObject
                        val key = keys.single { json.has(it) }
                        val target = json[key].asString
                        val id = ResourceLocation(target.substringBefore('['))
                        val filter = if ('[' in target) {
                            require(target.endsWith(']'))
                            selector(target.substringAfter('[').dropLast(1))
                        } else emptyMap()
                        val priority = json["priority"]?.asInt ?: MassDatapackResolver.decideDefaultPriority(origin)
                        val excluded = json["exclude"]?.asJsonArray?.map { ResourceLocation(it.asString) }?.toSet().orEmpty()
                        fun rule(properties: JsonObject, conditions: Map<String, String>) {
                            rules.add(Rule(id, key.endsWith("tag"), key.startsWith("fluid"), priority,
                                excluded, conditions, properties))
                        }
                        val states = json["states"]?.asJsonObject
                        if (states == null || json.keySet().any { it !in setOf(key, "priority", "states", "exclude") })
                            rule(json, filter)
                        states?.entrySet()?.forEach { (state, values) ->
                            val conditions = selector(state)
                            require(conditions.keys.none { it in filter })
                            rule(values.asJsonObject, filter + conditions)
                        }
                    } catch (ex: RuntimeException) {
                        logger.error("Invalid physics properties in {}", origin, ex)
                    }
                }
            }
            val sorted = rules.asReversed().sortedWith(compareBy<Rule> { it.priority }
                .thenBy { !it.tag }.thenBy { it.selector.size })
            return resolve(sorted, includeTags = false)
        }

        private fun resolve(rules: List<Rule>, includeTags: Boolean): PhysicsProperties {
            val result = PhysicsProperties(rules)
            for (rule in rules) {
                if (rule.tag && !includeTags) continue
                try {
                    if (rule.fluid) result.addFluids(rule) else result.addBlocks(rule)
                } catch (ex: RuntimeException) {
                    logger.error("Invalid physics properties for {}", rule.id, ex)
                }
            }
            return result
        }

        private fun selector(text: String): Map<String, String> {
            val result = mutableMapOf<String, String>()
            for (pair in text.split(',')) {
                val parts = pair.split('=').map(String::trim)
                require(parts.size == 2 && parts.none(String::isEmpty) && result.put(parts[0], parts[1]) == null) {
                    "Invalid state selector $text"
                }
            }
            return result
        }

        private fun JsonObject.number(key: String, allowNegative: Boolean = false): Double? = get(key)?.asDouble?.also {
            require(it.isFinite() && (allowNegative || it >= 0.0)) { "Invalid $key" }
        }

        private fun JsonObject.mixingGroup(): String? = get("fluid_mixing_group")?.asString?.let {
            require(it.isNotBlank())
            ResourceLocation(it).toString()
        }

        private fun parseShape(element: JsonElement): List<AABBi> {
            if (element.isJsonPrimitive) return when (element.asString) {
                "empty" -> emptyList()
                "full" -> listOf(AABBi(0, 0, 0, 15, 15, 15))
                else -> throw IllegalArgumentException("Expected a box, list of boxes, full or empty")
            }
            val shape = element.asJsonArray
            val boxes = if (shape.size() > 0 && shape[0].isJsonPrimitive) listOf(element) else shape.toList()
            return boxes.map { box ->
                val values = box.asJsonArray
                require(values.size() == 6)
                val v = values.map { it.asBigDecimal.intValueExact() }
                require(v.all { it in 0..15 } && (0..2).all { v[it] <= v[it + 3] })
                AABBi(v[0], v[1], v[2], v[3], v[4], v[5])
            }
        }
    }
}
