package org.valkyrienskies.mod.common.config

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener
import net.minecraft.util.profiling.ProfilerFiller
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.util.AerodynamicUtils
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.yRange
import org.valkyrienskies.mod.util.DEFAULT_WORLD_GRAVITY
import org.valkyrienskies.mod.util.logger

object DimensionParametersResolver: SimpleJsonResourceReloadListener(Gson(), "vs_dimension_parameters") {

    val logger = logger("(Valkyrien Skies) Bloon Factory").logger
    @Volatile
    var dimensionMap: Map<String, Parameters> = hashMapOf()

    @JvmStatic
    fun registerDimension(world: VsiServerShipWorld, level: ServerLevel) {
        val id = level.dimensionId
        if (id in world.dimensionToGroundBodyIdImmutable) return
        val params = dimensionMap[id] ?: defaults(id)
        world.addDimension(id, level.yRange, params.gravity, params.seaLevel, params.maxY)
        world.updateAirResistance(id, params.airResistance)
    }

    @JvmStatic
    fun reloadDimension(world: VsiServerShipWorld, id: String, previous: Parameters?, next: Parameters?) {
        if (previous == next && previous?.airResistance == next?.airResistance) return
        val params = next ?: defaults(id)
        world.updateDimension(id, params.gravity, params.seaLevel, params.maxY)
        world.updateAirResistance(id, params.airResistance)
    }

    private fun defaults(id: String) = Parameters(AerodynamicUtils.DEFAULT_MAX,
        if (id == "minecraft:dimension:minecraft:overworld") 63.0 else AerodynamicUtils.DEFAULT_SEA_LEVEL)

    override fun apply(
        objects: Map<ResourceLocation?, JsonElement?>,
        resourceManager: ResourceManager,
        profiler: ProfilerFiller
    ) {
        dimensionMap = resolve(objects)
    }

    internal fun resolve(objects: Map<ResourceLocation?, JsonElement?>): Map<String, Parameters> {
        val entries = mutableListOf<Triple<ResourceLocation, Int, JsonObject>>()
        for ((key, value) in objects) {
            if (key == null || value == null) continue
            for (element in if (value.isJsonArray) value.asJsonArray else listOf(value)) {
                try {
                    val json = element.asJsonObject
                    entries.add(Triple(key, json["priority"]?.asInt ?: 0, json))
                } catch (e: RuntimeException) {
                    logger.error("Invalid dimension parameters in {}", key, e)
                }
            }
        }
        val settings = mutableMapOf<String, Parameters>()
        for ((key, priority, json) in entries.asReversed().sortedBy { it.second }) {
            try {
                val name = requireNotNull(json["dimensionId"]) { "Missing dimensionId" }.asString
                val id = if (name.startsWith("minecraft:dimension:")) name else "minecraft:dimension:${ResourceLocation(name)}"
                val base = settings[id] ?: defaults(id)
                val gravity = json["gravity"]?.asJsonArray?.let {
                    require(it.size() == 3) { "Expected three gravity components" }
                    Vector3d(it[0].asDouble, it[1].asDouble, it[2].asDouble)
                } ?: base.gravity
                val maxY = json["maxYPos"]?.asDouble ?: base.maxY
                val seaLevel = json["seaLevel"]?.asDouble ?: base.seaLevel
                val airResistance = json["airResistance"]?.asDouble ?: base.airResistance
                require(gravity.isFinite) { "Gravity must be finite" }
                require(maxY.isFinite() && seaLevel.isFinite() &&
                    (maxY <= 0.0 || maxY > seaLevel && (maxY - seaLevel).isFinite())) { "Invalid atmosphere height" }
                require(airResistance.isFinite() && airResistance >= 0.0) { "Invalid air resistance multiplier" }
                settings[id] = Parameters(maxY, seaLevel, gravity,
                    json["disableVoidSaving"]?.asBoolean ?: base.disableVoidSaving,
                    json["voidHeight"]?.asInt ?: base.voidHeight, priority).also { it.airResistance = airResistance }
            } catch (e: RuntimeException) {
                logger.error("Invalid dimension parameters in {}", key, e)
            }
        }
        return settings
    }

    /**
     * Data class representing the atmospheric parameters for a dimension.
     *
     * @param maxY The maximum Y value in the world, representing the top of the atmosphere. Not the same as the build height limit- this is the Y value representing the top
     * of the dimension's atmosphere, and determines the squash factor of the atmosphere's gradient
     * @param seaLevel The Y value representing sea level in the dimension. This is the Y value where the atmosphere is at its densest, and any Y levels below are equal to this value.
     * @param gravity The gravitational acceleration in the dimension, in m/s^2. Defaults to DEFAULT_WORLD_GRAVITY, or (0, -10, 0). Should be a negative value if downward.
     * @param disableVoidSaving if true, ships will fall into the void indefinitely
     * @param voidHeight the height at which the void death layer is. All vanilla dimensions use -64
     */
    data class Parameters(
        val maxY: Double, val seaLevel: Double, var gravity: Vector3dc = DEFAULT_WORLD_GRAVITY,
        val disableVoidSaving: Boolean = false, val voidHeight: Int = -64, val priority: Int = -1
    ) {
        var airResistance: Double = 1.0
            internal set
    }
}
