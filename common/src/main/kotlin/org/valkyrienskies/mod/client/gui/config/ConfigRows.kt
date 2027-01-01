package org.valkyrienskies.mod.client.gui.config

import net.minecraft.network.chat.Component
import org.valkyrienskies.mod.api.config.VSConfigFile
import org.valkyrienskies.mod.common.command.commands.ConfigCommand
import org.valkyrienskies.mod.common.config.VSConfigEdits

internal enum class RowKind { TOGGLE, CYCLE, SLIDER, NUMBER, TEXT }

internal data class RowId(val file: VSConfigFile, val key: String)

internal class ConfigRow(
    val file: VSConfigFile, val key: String, val label: String, val description: String, val category: String,
    val section: String?, val kind: RowKind, val options: List<String>, val min: Double?, val max: Double?,
    val default: String, val integral: Boolean
) {
    val where = if (section == null) category else "$category › $section"

    // Shows the EXPERIMENTAL badge if the description, category or subcategory contains "experimental".
    val experimental = description.contains("experimental", true) || where.contains("experimental", true)

    val id = RowId(file, key)

    fun saved(): String = ConfigCommand.formatValue(VSConfigEdits.entries(file)[key]!!.configValue.get())
}

// A config file's entries by category in the order the spec declares them
internal class ConfigTab(val file: VSConfigFile, val loaded: Boolean, val categories: List<Pair<String, List<ConfigRow>>>) {
    val label: Component get() = file.label
}

internal object ConfigRows {

    /**
     * The tab for [file] or null if it has no entries. An unloaded spec (a server file outside a world) has no rows
     * unless [fromFiles] is true. Its values then come from files the screen reads itself.
     */
    fun tab(file: VSConfigFile, fromFiles: Boolean = false): ConfigTab? {
        val entries = VSConfigEdits.entries(file)
        if (entries.isEmpty()) return null
        if (!file.spec.isLoaded && !fromFiles) return ConfigTab(file, false, emptyList())

        val general = Component.translatable("valkyrienskies.config.general").string
        val categories = LinkedHashMap<String, MutableList<ConfigRow>>()
        categories[general] = mutableListOf()
        for ((key, entry) in entries) {
            val path = entry.configValue.path
            val category = if (path.size == 1) general else path.first()
            val section = if (path.size > 2) path.subList(1, path.size - 1).joinToString(" › ") else null
            categories.getOrPut(category) { mutableListOf() }.add(row(file, key, path.last(), entry, category, section))
        }
        val ordered = categories.filterValues { it.isNotEmpty() }.map { (category, rows) ->
            // A category's own entries come before its subcategories'
            val (own, nested) = rows.partition { it.section == null }
            val bySubcategory = nested.groupBy { it.section }.values.flatten()
            category to own + bySubcategory
        }
        return ConfigTab(file, file.spec.isLoaded, ordered)
    }

    private fun row(
        file: VSConfigFile, key: String, name: String, entry: VSConfigEdits.Entry, category: String, section: String?
    ): ConfigRow {
        val default = entry.spec.default
        val (min, max) = range(entry)
        val kind = when (default) {
            is Boolean -> RowKind.TOGGLE
            is Enum<*> -> RowKind.CYCLE
            is Double -> if (min != null && max != null) RowKind.SLIDER else RowKind.NUMBER
            is Number -> RowKind.NUMBER
            else -> RowKind.TEXT
        }
        val options = (default as? Enum<*>)?.declaringJavaClass?.enumConstants?.map { it.name } ?: emptyList()
        return ConfigRow(file, key, humanize(entry.model?.name ?: name), description(entry), category, section, kind,
            options, min, max, ConfigCommand.formatValue(default), default is Int || default is Long)
    }

    // The model's bounds or those in the "Range: min ~ max" line ForgeConfigSpec adds to a ranged entry's comment.
    private fun range(entry: VSConfigEdits.Entry): Pair<Double?, Double?> {
        entry.model?.let { model -> return (model.min as? Number)?.toDouble() to (model.max as? Number)?.toDouble() }
        val bounds = entry.spec.comment.orEmpty().lines().firstOrNull { it.startsWith("Range:") }
            ?.removePrefix("Range:")?.split("~")?.takeIf { it.size == 2 } ?: return null to null
        return bounds[0].trim().toDoubleOrNull() to bounds[1].trim().toDoubleOrNull()
    }

    // The model's description or the spec comment without the range and allowed-values lines Forge adds to it.
    private fun description(entry: VSConfigEdits.Entry): String = entry.model?.description
        ?: entry.spec.comment.orEmpty().lines().filterNot { it.startsWith("Range:") || it.startsWith("Allowed Values:") }
            .joinToString(" ").trim()

    // `shipShadowStrength` to "Ship shadow strength"
    fun humanize(name: String): String =
        name.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}
