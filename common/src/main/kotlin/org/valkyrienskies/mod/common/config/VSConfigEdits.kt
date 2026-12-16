package org.valkyrienskies.mod.common.config

import com.electronwill.nightconfig.core.UnmodifiableConfig
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.ForgeConfigSpec
import org.valkyrienskies.core.internal.config.VsiConfigModelEntry
import org.valkyrienskies.mod.api.config.VSConfigApi
import org.valkyrienskies.mod.api.config.VSConfigFile
import org.valkyrienskies.mod.common.command.commands.ConfigCommand
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.networking.ConfigEditEntry
import org.valkyrienskies.mod.common.networking.PacketConfigEdits
import org.valkyrienskies.mod.common.networking.VsMessages
import org.valkyrienskies.mod.common.playerWrapper
import java.util.IdentityHashMap

object VSConfigEdits {

    private class Entry(
        val spec: ForgeConfigSpec.ValueSpec, val configValue: ForgeConfigSpec.ConfigValue<*>, val model: VsiConfigModelEntry<*>?
    )

    private val entriesByFile = IdentityHashMap<VSConfigFile, Map<String, Entry>>()

    private fun entries(file: VSConfigFile): Map<String, Entry> = entriesByFile.getOrPut(file) {
        val models = file.model?.let(VSConfigApi::entriesByPath).orEmpty()
        val out = LinkedHashMap<String, Entry>()
        fun walk(config: UnmodifiableConfig) {
            for (value in config.valueMap().values) when (value) {
                is UnmodifiableConfig -> walk(value)
                is ForgeConfigSpec.ConfigValue<*> ->
                    out[value.path.joinToString(".")] = Entry(file.spec.getRaw(value.path), value, models[value.path])
            }
        }
        walk(file.spec.values)
        out
    }

    // Unlike the command's parsing, nothing invalid falls back to another value.
    private fun parse(entry: Entry, text: String): Any? {
        val current = entry.configValue.get() ?: return null
        val trimmed = text.trim()
        val parsed: Any? = try {
            when (current) {
                is List<*> -> ConfigCommand.parseList(trimmed, entry.model?.default as? List<*> ?: current)
                is String -> text
                is Boolean -> trimmed.lowercase().toBooleanStrictOrNull()
                is Enum<*> -> current.declaringJavaClass.enumConstants.firstOrNull { it.name.equals(trimmed, true) }
                is Int -> trimmed.toIntOrNull()
                is Long -> trimmed.toLongOrNull()
                is Double -> trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }
                else -> null
            }
        } catch (_: IllegalArgumentException) {
            null
        }
        return parsed?.takeIf { entry.spec.test(it) }
    }

    // Returns the applied value as text or null if [text] is not a valid value for [key].
    fun applyText(file: VSConfigFile, key: String, text: String, save: Boolean): String? {
        val entry = entries(file)[key] ?: return null
        val value = parse(entry, text) ?: return null
        setValue(entry.configValue, value, save)
        entry.model?.let { updateModel(file, it, entry.configValue, value) }
        return ConfigCommand.formatValue(value)
    }

    private fun setValue(configValue: ForgeConfigSpec.ConfigValue<*>, value: Any, save: Boolean) {
        @Suppress("UNCHECKED_CAST")
        (configValue as ForgeConfigSpec.ConfigValue<Any>).set(value)
        if (save) {
            try {
                configValue.save()
            } catch (_: Exception) {
            }
        }
    }

    private fun updateModel(file: VSConfigFile, model: VsiConfigModelEntry<*>, configValue: ForgeConfigSpec.ConfigValue<*>, value: Any) {
        val previous = model.getValue()
        // Forge keeps Float entries as Double; the model's field is a float
        val modelValue = if (model.default is Float && value is Double) value.toFloat() else value
        @Suppress("UNCHECKED_CAST")
        (model as VsiConfigModelEntry<Any>).setValue(modelValue)
        val type = VSConfigUpdater.vsFiles.entries.firstOrNull { it.value === file }?.key
        if (type != null && previous != modelValue) {
            VSGameEvents.configUpdated.emit(
                setOf(VSGameEvents.ConfigUpdateEntry(type, configValue.path.dropLast(1), model.name))
            )
        }
    }

    fun broadcast(server: MinecraftServer, edits: List<ConfigEditEntry>) {
        if (edits.isNotEmpty()) VsMessages.CONFIG_SYNC.sendToClients(server.playerList.players.map { it.playerWrapper }, PacketConfigEdits(edits))
    }
}
