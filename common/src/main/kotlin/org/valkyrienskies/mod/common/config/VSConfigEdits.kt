package org.valkyrienskies.mod.common.config

import com.electronwill.nightconfig.core.UnmodifiableConfig
import com.electronwill.nightconfig.core.io.WritingException
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.ForgeConfigSpec
import net.minecraftforge.fml.config.ModConfig
import org.valkyrienskies.core.internal.config.VsiConfigModelEntry
import org.valkyrienskies.mod.api.config.VSConfigApi
import org.valkyrienskies.mod.api.config.VSConfigFile
import org.valkyrienskies.mod.api.config.VSConfigScreens
import org.valkyrienskies.mod.common.command.commands.ConfigCommand
import org.valkyrienskies.mod.common.hooks.VSGameEvents
import org.valkyrienskies.mod.common.networking.ConfigEditEntry
import org.valkyrienskies.mod.common.networking.PacketConfigEdits
import org.valkyrienskies.mod.common.networking.VsMessages
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.util.logger
import java.io.InputStream
import java.nio.file.Path
import java.util.IdentityHashMap

object VSConfigEdits {

    // Where each Valkyrien Skies server config lives under a world's `serverconfig` or the global config folder.
    fun serverFileName(type: ConfigType): String = when (type) {
        ConfigType.SERVER -> "valkyrienskies/valkyrienskies-server.toml"
        ConfigType.CORE_SERVER -> "valkyrienskies/vs-core-server.toml"
        else -> throw IllegalArgumentException("$type is not a server config")
    }

    // Where server config files live outside a world as the loader's config handling sees it. Set by each loader.
    interface ServerConfigFolders {
        // The one folder every world's server configs come from or null where each world keeps its own.
        val shared: Path?
        // The defaults Forge copies into a world that lacks a server config.
        val defaults: Path
    }

    lateinit var folders: ServerConfigFolders

    // Opens a mod's own icon (its `logoFile` or `icon`) for the config screen's logo. Set by each loader.
    var modIcons: (modId: String) -> InputStream? = { null }

    class Entry(
        val spec: ForgeConfigSpec.ValueSpec, val configValue: ForgeConfigSpec.ConfigValue<*>, val model: VsiConfigModelEntry<*>?
    )

    private val logger by logger()

    private val entriesByFile = IdentityHashMap<VSConfigFile, Map<String, Entry>>()

    @Synchronized
    fun entries(file: VSConfigFile): Map<String, Entry> = entriesByFile.getOrPut(file) {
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

    fun serverFiles(): List<VSConfigFile> = VSConfigScreens.mods.flatMap { it.files }.filter { it.type == ModConfig.Type.SERVER && it.fileName != null }

    fun parse(file: VSConfigFile, key: String, text: String): Any? = entries(file)[key]?.let { parse(file, it, text) }

    // Unlike the command's parsing, nothing invalid falls back to another value.
    private fun parse(file: VSConfigFile, entry: Entry, text: String): Any? {
        // Outside a world server specs aren't loaded, and the default stands in for the live value's type
        val current = (if (file.spec.isLoaded) entry.configValue.get() else entry.spec.default) ?: return null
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

    // Returns the applied value as text, or null if [text] is not a valid value for [key] or could not be saved.
    fun applyText(file: VSConfigFile, key: String, text: String, save: Boolean): String? {
        val entry = entries(file)[key] ?: return null
        val value = parse(file, entry, text) ?: return null
        val saved = setValue(entry.configValue, value, save)
        // A config reload on another thread may have given the model a value that failed to save
        entry.model?.let { updateModel(file, it, entry.configValue, if (saved) value else entry.configValue.get()) }
        return if (saved) ConfigCommand.formatValue(value) else null
    }

    private fun setValue(configValue: ForgeConfigSpec.ConfigValue<*>, value: Any, save: Boolean): Boolean {
        @Suppress("UNCHECKED_CAST")
        configValue as ForgeConfigSpec.ConfigValue<Any>
        val previous = configValue.get()
        try {
            configValue.set(value)
            if (save) configValue.save()
            return true
        } catch (e: WritingException) {
            logger.error("Could not save config value ${configValue.path}", e)
            try {
                configValue.set(previous)
            } catch (_: WritingException) {
            }
            return false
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
