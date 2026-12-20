package org.valkyrienskies.mod.api.config

import com.electronwill.nightconfig.core.UnmodifiableConfig
import net.minecraftforge.common.ForgeConfigSpec
import net.minecraftforge.fml.config.ModConfig
import org.valkyrienskies.core.impl.api_impl.config.VsiConfigModelImpl
import org.valkyrienskies.core.internal.config.VsiConfigModel
import org.valkyrienskies.core.internal.config.VsiConfigModelCategory
import org.valkyrienskies.core.internal.config.VsiConfigModelEntry
import org.valkyrienskies.mod.common.config.ConfigType
import org.valkyrienskies.mod.common.hooks.VSGameEvents.ConfigUpdateEntry
import kotlin.collections.iterator

object VSConfigApi {

    @JvmStatic
    fun buildVSConfigModel(annotatedConfigObject: Any) =
        VsiConfigModelImpl.build(annotatedConfigObject)

    @JvmStatic
    fun buildForgeConfigSpec(
        configCategory: VsiConfigModelCategory,
        builder: ForgeConfigSpec.Builder,
        forgeConfigValueConsumer: (String, ForgeConfigSpec.ConfigValue<*>) -> Unit = { a, b -> },
        path: List<String> = emptyList(),
        pathAwareConsumer: (List<String>, VsiConfigModelEntry<*>, ForgeConfigSpec.ConfigValue<*>) -> Unit? = {a, b, c ->}
    ): ForgeConfigSpec.Builder {
        for (node in configCategory.children) {
            val entry = node.value
            if (entry is VsiConfigModelCategory) {
                builder.push(entry.title)
                buildForgeConfigSpec(entry, builder, forgeConfigValueConsumer, path + entry.title, pathAwareConsumer)
                builder.pop()
            } else if (entry is VsiConfigModelEntry<*>){
                val value = defineNode(builder, entry)
                forgeConfigValueConsumer.invoke(entry.name, value)
                pathAwareConsumer.invoke(path + entry.name, entry, value)
            }
        }
        return builder
    }

    /**
     * Binary-compatibility overload for addons compiled before the path-aware config API was added.
     */
    @Deprecated("Binary-compatibility overload for addons compiled before the path-aware config API was added.")
    @JvmStatic
    @JvmName("buildForgeConfigSpec")
    fun buildForgeConfigSpecCompat(
        configCategory: VsiConfigModelCategory,
        builder: ForgeConfigSpec.Builder,
        forgeConfigValueConsumer: (String, ForgeConfigSpec.ConfigValue<*>) -> Unit
    ): ForgeConfigSpec.Builder = buildForgeConfigSpec(
        configCategory,
        builder,
        forgeConfigValueConsumer,
        emptyList()
    )

    @Deprecated("Binary-compatibility overload for addons compiled before the path-aware config API was added.")
    @JvmStatic
    @JvmName("buildForgeConfigSpec\$default")
    @Suppress("UNUSED_PARAMETER")
    fun buildForgeConfigSpecDefaultCompat(
        configCategory: VsiConfigModelCategory,
        builder: ForgeConfigSpec.Builder,
        forgeConfigValueConsumer: ((String, ForgeConfigSpec.ConfigValue<*>) -> Unit)?,
        mask: Int,
        ignored: Any?
    ): ForgeConfigSpec.Builder {
        val consumer = if ((mask and 0x4) != 0 || forgeConfigValueConsumer == null) {
            { _: String, _: ForgeConfigSpec.ConfigValue<*> -> }
        } else {
            forgeConfigValueConsumer
        }
        return buildForgeConfigSpec(configCategory, builder, consumer)
    }

    @JvmStatic
    fun VsiConfigModel.update(forgeConfig: ModConfig, configType: ConfigType, updatedEntries: MutableSet<ConfigUpdateEntry>) {
        updateFrom(forgeConfig.configData, configType, updatedEntries)
    }

    /** [update] from loaded config data. */
    internal fun VsiConfigModel.updateFrom(configData: UnmodifiableConfig, configType: ConfigType, updatedEntries: MutableSet<ConfigUpdateEntry>) {
        root.forEachEntry { category, node ->
            val forgeKey = (category + node.name).joinToString(".")
            configData.get<Any>(forgeKey)?.let { newValue ->
                val defaultValue = node.default
                if (defaultValue != null) {
                    val convertedValue = when {
                        // Handle Float stored as Double in Forge config
                        defaultValue is Float && newValue is Double -> newValue.toFloat()
                        // Handle Long stored as Int (TOML reads whole numbers that fit in an Int as Int)
                        defaultValue is Long && newValue is Int -> newValue.toLong()
                        // Lists: every element must fit the default's element type (list classes differ)
                        defaultValue is List<*> -> (newValue as? List<*>)?.let { convertList(defaultValue, it) }
                        // Handle existing enum value stored as String
                        defaultValue is Enum<*> -> {
                            when (newValue) {
                                is String -> {
                                    // Convert string name to enum instance
                                    @Suppress("UNCHECKED_CAST")
                                    val enumConstants = defaultValue.declaringJavaClass.enumConstants as Array<Enum<*>>
                                    enumConstants.find { it.name.equals(newValue, ignoreCase = true) }
                                }
                                is Enum<*> -> newValue
                                else -> null
                            }
                        }
                        defaultValue::class.isInstance(newValue) -> newValue
                        else -> null
                    }

                    if (convertedValue != null && convertedValue != node.getValue()) {
                        updatedEntries.add(ConfigUpdateEntry(configType, category, node.name))
                    }

                    if (convertedValue != null) {
                        @Suppress("UNCHECKED_CAST")
                        (node as VsiConfigModelEntry<Any>).setValue(convertedValue)
                    }
                }
            }
        }
    }

    /** The element type of a list option: that of its default's first element, or String for an empty default. */
    internal fun listElementType(default: List<*>): Class<*> = default.firstOrNull()?.javaClass ?: String::class.java

    /** [value] as an element of a list of [type] (whole numbers widen to Long/Double), or null if it can't be one. */
    internal fun listElement(value: Any?, type: Class<*>): Any? = when (type) {
        String::class.java -> value as? String
        Int::class.javaObjectType -> value as? Int
        Long::class.javaObjectType -> (value as? Int)?.toLong() ?: value as? Long
        Double::class.javaObjectType -> (value as? Number)?.toDouble()
        Boolean::class.javaObjectType -> value as? Boolean
        else -> value?.takeIf { type.isInstance(it) }
    }

    /** [loaded] converted to the element type of [default], or null if any element doesn't fit. */
    private fun convertList(default: List<*>, loaded: List<*>): List<Any>? {
        val elementType = listElementType(default)
        return loaded.map { listElement(it, elementType) ?: return null }
    }

    // Maps each entry's path in the Forge config spec (its category names, then its own name) to the entry.
    internal fun entriesByPath(model: VsiConfigModel): Map<List<String>, VsiConfigModelEntry<*>> =
        buildMap { model.root.forEachEntry { category, entry -> put(category + entry.name, entry) } }

    private fun VsiConfigModelCategory.forEachEntry(category: List<String> = emptyList(), callback: (List<String>, VsiConfigModelEntry<*>) -> Unit) {
        for (node in children) {
            val value = node.value
            if (value is VsiConfigModelEntry<*>) {
                callback(category, value)
            } else if (value is VsiConfigModelCategory) {
                value.forEachEntry(category + value.title, callback)
            }
        }
    }

    private fun defineNode(
        builder: ForgeConfigSpec.Builder,
        entry: VsiConfigModelEntry<*>
    ): ForgeConfigSpec.ConfigValue<*> {
        fun <T> define(v: T) = builder.define<T>(entry.name, v)

        @Suppress("UNCHECKED_CAST")
        fun <T : Enum<T>> defineEnum(builder: ForgeConfigSpec.Builder, value: Enum<*>): ForgeConfigSpec.EnumValue<*> {
            return builder.defineEnum(entry.name, value as T)
        }

        fun <T : Comparable<T>> defineNumeric(v: T) =
            if (v is Long) {
                // Always a range, so the spec accepts any whole number: TOML has one integer type, and NightConfig
                // reads values that fit in an Int back as Int. A plain define(Long) rejects those, so Forge would
                // "correct" the file on every load, and its file watcher then reloads the corrected file forever.
                builder.defineInRange(entry.name, v, entry.min as Long? ?: Long.MIN_VALUE, entry.max as Long? ?: Long.MAX_VALUE)
            } else if (entry.min == null || entry.max == null) {
                define(if (v is Float) v.toDouble() else v)
            } else {
                when (v) {
                    is Int -> builder.defineInRange(entry.name, v, entry.min as Int, entry.max as Int)
                    is Float -> builder.defineInRange(entry.name, v.toDouble(), (entry.min as Float).toDouble(), (entry.max as Float).toDouble())
                    is Double -> builder.defineInRange(entry.name, v, entry.min as Double, entry.max as Double)
                    else -> throw IllegalArgumentException("Non numeric type $v not accepted")
                }
            }


        entry.description?.let(builder::comment)

        return when (val v = entry.getValue()) {
            is List<*> -> {
                val elementType = listElementType(entry.default as? List<*> ?: v)
                @Suppress("UNCHECKED_CAST")
                builder.defineListAllowEmpty(listOf(entry.name), { v as List<Any> }, { listElement(it, elementType) != null })
            }
            is Int -> defineNumeric(v)
            is Long -> defineNumeric(v)
            is Float -> defineNumeric(v)
            is Double -> defineNumeric(v)
            is Boolean -> define(v)
            is String -> define(v)
            is Enum<*> -> defineEnum(builder, v)
            else -> {
                throw IllegalArgumentException("invalid config type $v of class ${v?.javaClass}")
            }
        }
    }
}
