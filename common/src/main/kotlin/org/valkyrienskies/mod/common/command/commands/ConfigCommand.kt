package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.network.chat.Component.translatable
import net.minecraftforge.fml.config.ModConfig
import org.valkyrienskies.core.impl.api_impl.config.ConfigPhysicsBackendType
import org.valkyrienskies.mod.api.config.VSConfigApi
import org.valkyrienskies.mod.common.config.ConfigType
import org.valkyrienskies.mod.common.config.VSConfigEdits
import org.valkyrienskies.mod.common.config.VSConfigUpdater
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.networking.ConfigEditEntry
import java.util.concurrent.CompletableFuture

object ConfigCommand {

    const val CONFIG_PROP_NOT_FOUND = "command.valkyrienskies.config.not_found"
    const val CONFIG_PROP_RESULT = "command.valkyrienskies.config.result"
    const val CONFIG_PROP_SET = "command.valkyrienskies.config.set"
    const val CONFIG_PROP_INVALID = "command.valkyrienskies.config.invalid"
    const val CONFIG_PROP_SAVE_FAILED = "command.valkyrienskies.config.save_failed"

    private val CONFIG_TYPES = linkedMapOf(
        "core" to ConfigType.CORE_SERVER,
        "server" to ConfigType.SERVER,
        "common" to ConfigType.COMMON,
        "client" to ConfigType.CLIENT
    )

    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        val config = literal("config")
            .requires { it.hasPermission(VSGameConfig.SERVER.Commands.configCommandPerms) }

        for ((typeName, configType) in CONFIG_TYPES) {
            registerGet(config, typeName, configType)
            registerEdit(config, typeName, configType)
        }

        vs.then(config)
    }

    private fun registerGet(config: LiteralArgumentBuilder<CommandSourceStack>, typeName: String, configType: ConfigType) {
        config.then(literal("get")
            .then(literal(typeName)
                .then(argument("path", StringArgumentType.greedyString())
                    .suggests { _, builder -> suggestPath(configType, builder) }
                    .executes {
                        val input = StringArgumentType.getString(it, "path")
                        val resultEntry = VSConfigUpdater.pathAwareConfigValuesMap.get(configType)!!.get(input)?.second

                        if (resultEntry == null) {
                            it.source.sendFailure(
                                //"No such $typeName config entry: $input.trim()"
                                translatable(CONFIG_PROP_NOT_FOUND, typeName, input.trim())
                            )
                            return@executes 0
                        }

                        val result = resultEntry.get()

                        it.source.sendSuccess(
                            {
                                //"$input is set to $result"
                                translatable(CONFIG_PROP_RESULT, input, formatValue(result))
                            },
                            true
                        )

                        if (result is Number) {
                            return@executes result.toInt()
                        }

                        if (result is Enum<*>) {
                            return@executes result.ordinal
                        }

                        if (result is Boolean) {
                            return@executes result.compareTo(false)
                        }

                        return@executes 1
                    }
                )
            )
        )
    }

    private fun registerEdit(config: LiteralArgumentBuilder<CommandSourceStack>, typeName: String, configType: ConfigType) {
        config.then(literal("edit")
            .then(literal(typeName)
                .then(argument("path", StringArgumentType.string())
                    .suggests { _, builder -> suggestPath(configType, builder) }
                    .then(argument("value", StringArgumentType.string())
                        .suggests { c, builder -> suggestValue(StringArgumentType.getString(c, "path"), configType, builder) }
                        .executes {
                            val input = StringArgumentType.getString(it, "path")
                            val entryPair = VSConfigUpdater.pathAwareConfigValuesMap.get(configType)!!.get(input)

                            if (entryPair == null) {
                                it.source.sendFailure(
                                    //"No such $typeName config entry: $input.trim()"
                                    translatable(CONFIG_PROP_NOT_FOUND, typeName, input.trim())
                                )
                                return@executes 0
                            }

                            val modelEntry = entryPair.first
                            val resultEntry = entryPair.second
                            val valueString = StringArgumentType.getString(it, "value")
                            val desiredType = resultEntry.get()

                            val default = modelEntry.default
                            val value = if (default is ConfigPhysicsBackendType) {
                                val backend = ConfigPhysicsBackendType.values().firstOrNull { b -> b.name.equals(valueString, true) }
                                if (backend == null) {
                                    it.source.sendFailure(translatable("command.valkyrienskies.backend.invalid", valueString))
                                    return@executes 0
                                }
                                if (!BackendCommand.canSwitch(it.source, backend)) return@executes 0
                                backend
                            } else if (desiredType is List<*>) {
                                parseList(valueString, default as? List<*> ?: desiredType)
                            } else {
                                stringToType(valueString, desiredType)
                            }

                            // Checked the same way clients check it, so the server can't keep a value that clients would reject
                            val file = VSConfigUpdater.vsFiles.getValue(configType)
                            val key = resultEntry.path.joinToString(".")
                            val applied = VSConfigEdits.applyText(file, key, formatValue(value), save = true)
                            if (applied == null) {
                                val valid = VSConfigEdits.parse(file, key, formatValue(value)) != null
                                val message = if (valid) CONFIG_PROP_SAVE_FAILED else CONFIG_PROP_INVALID
                                it.source.sendFailure(translatable(message, formatValue(value), input))
                                return@executes 0
                            }
                            if (file.type == ModConfig.Type.SERVER) {
                                VSConfigEdits.broadcast(it.source.server, listOf(ConfigEditEntry(file.reference, key, applied)))
                            }

                            it.source.sendSuccess(
                                {
                                    //"Set $input value: $old -> $new"
                                    translatable(CONFIG_PROP_SET, input, formatValue(desiredType), applied)
                                },
                                true
                            )

                            1
                        }
                    )

                )
            )
        )
    }

    /** Lists print as their comma-separated elements, enums as their name; everything else as itself. */
    internal fun formatValue(value: Any?): String = when (value) {
        is List<*> -> value.joinToString(", ")
        is Enum<*> -> value.name
        else -> value.toString()
    }

    /**
     * Parses comma-separated [input] for a list option whose default is [default]: elements are trimmed, blank ones
     * dropped, and each is converted to the default's element type. An element that doesn't parse throws.
     */
    internal fun parseList(input: String, default: List<*>): List<Any> {
        val elementType = VSConfigApi.listElementType(default)
        return input.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { element ->
            val parsed: Any? = when (elementType) {
                String::class.java -> element
                Int::class.javaObjectType -> element.toIntOrNull()
                Long::class.javaObjectType -> element.toLongOrNull()
                Double::class.javaObjectType -> element.toDoubleOrNull()
                Boolean::class.javaObjectType -> element.lowercase().toBooleanStrictOrNull()
                else -> null
            }
            parsed ?: throw IllegalArgumentException("'$element' is not a valid ${elementType.simpleName}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> stringToType(
        valueString: String,
        desiredTypeInstance: T
    ): T {
        if (desiredTypeInstance is String) {
            return valueString as T
        }

        if (desiredTypeInstance is Boolean) {
            if (valueString == "0") return false as T
            if (valueString == "1") return true as T
            if (valueString.lowercase() == "false") return false as T
            if (valueString.lowercase() == "true") return true as T
            return false as T
        }

        if (desiredTypeInstance is Enum<*>) {
            try {
                return java.lang.Enum.valueOf(desiredTypeInstance.javaClass as Class<out Enum<*>>, valueString) as T
            } catch (_: IllegalArgumentException) {
                // The string wasn't a valid enum value
            }
        }

        if (desiredTypeInstance is Int) {
            return valueString.toInt() as T
        }

        if (desiredTypeInstance is Double) {
            return valueString.toDouble() as T
        }

        return desiredTypeInstance
    }

    private fun suggestPath(
        configType: ConfigType,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        val typedSoFar = builder.remaining

        val matchingKeys = VSConfigUpdater.pathAwareConfigValuesMap
            .get(configType)!!
            .filterKeys { it.startsWith(typedSoFar, ignoreCase = true) }
            .keys.toList()

        matchingKeys.forEach { builder.suggest(it) }
        return builder.buildFuture()
    }

    private fun suggestValue(
        path: String,
        configType: ConfigType,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        val resultEntry = VSConfigUpdater.pathAwareConfigValuesMap.get(configType)!!.get(path)
            ?: return builder.buildFuture()

        val desiredType = resultEntry.second.get()

        if (desiredType is Int) {
            val min = (resultEntry.first.min ?: 0) as Int
            builder.suggest(min)

            val max = resultEntry.first.max as? Int
            if (max != null) {
                // If the range is less than 5, suggest all possible values
                if ((max - min) < 5) {
                    for (i in min+1..max) {
                        builder.suggest(i)
                    }
                } else {
                    builder.suggest(max)
                }
            }
        }

        if (desiredType is Double) {
            val min = (resultEntry.first.min ?: 0.0) as Double
            builder.suggest(min.toString())
            val max = resultEntry.first.max as? Double
            if (max != null) {
                builder.suggest(max.toString())
            }
        }

        if (desiredType is Boolean) {
            builder.suggest("true")
            builder.suggest("false")
        }

        if (desiredType is Enum<*>) {
            (desiredType.javaClass as Class<out Enum<*>>).enumConstants.forEach { enum ->
                builder.suggest(enum.name)
            }
        }

        if (desiredType is List<*>) {
            builder.suggest(StringArgumentType.escapeIfRequired(desiredType.joinToString(",")))
        }

        return builder.buildFuture()
    }
}
