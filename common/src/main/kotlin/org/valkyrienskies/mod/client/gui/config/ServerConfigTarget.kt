package org.valkyrienskies.mod.client.gui.config

import com.electronwill.nightconfig.core.file.CommentedFileConfig
import com.electronwill.nightconfig.core.io.ParsingException
import com.electronwill.nightconfig.core.io.WritingException
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import org.valkyrienskies.mod.api.config.VSConfigFile
import org.valkyrienskies.mod.common.command.commands.ConfigCommand
import org.valkyrienskies.mod.common.config.VSConfigEdits
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture

/**
 * Server config files the screen edits while no world is open: one world's `serverconfig`, defaultconfig, or global config.
 */
internal class ServerConfigTarget private constructor(
    val id: String, val label: Component, private val dir: Path, val locked: Boolean, val menuNote: Component,
    val icon: Path? = null,
    private val seed: Path? = null
) {
    private val cache = IdentityHashMap<VSConfigFile, Map<String, String>>()

    private fun path(file: VSConfigFile) = dir.resolve(file.fileName!!)

    // The value [row] has in this target's file as the screen shows it; the default where the file has none.
    fun saved(row: ConfigRow): String = cache.getOrPut(row.file) { read(row.file) }[row.key] ?: row.default

    private fun source(file: VSConfigFile): Path? =
        path(file).takeIf { Files.exists(it) } ?: seed?.resolve(file.fileName!!)?.takeIf { Files.exists(it) }

    private fun read(file: VSConfigFile): Map<String, String> {
        val path = source(file) ?: return emptyMap()
        val config = CommentedFileConfig.of(path)
        try {
            try {
                config.load()
            } catch (_: ParsingException) {
                return emptyMap()
            }
            return VSConfigEdits.entries(file).mapNotNull { (key, entry) ->
                val raw = config.get<Any?>(entry.configValue.path) ?: return@mapNotNull null
                val value = VSConfigEdits.parse(file, key, ConfigCommand.formatValue(raw)) ?: return@mapNotNull null
                key to ConfigCommand.formatValue(value)
            }.toMap()
        } finally {
            config.close()
        }
    }

    // Writes [edits] (keys and values as the screen shows them) to [file] here; returns the keys it wrote.
    fun write(file: VSConfigFile, edits: Map<String, String>): List<String> {
        val path = path(file)
        Files.createDirectories(path.parent)
        // Forge fills a world's missing config file from `defaultconfigs`.
        // Copy it now, so settings not edited here can keep those defaults.
        source(file)?.takeIf { it != path }?.let { Files.copy(it, path) }
        // Written in place because an async write that fails never wakes close(), which then waits forever
        val config = CommentedFileConfig.builder(path).sync().preserveInsertionOrder().build()
        try {
            if (Files.exists(path)) config.load()
            val written = edits.mapNotNull { (key, text) ->
                val value = VSConfigEdits.parse(file, key, text) ?: return@mapNotNull null
                val entry = VSConfigEdits.entries(file)[key] ?: return@mapNotNull null
                config.set<Any>(entry.configValue.path, if (value is Enum<*>) value.name else value)
                key
            }
            config.save()
            return written
        } catch (e: ParsingException) {
            throw IOException(e)
        } catch (e: WritingException) {
            throw IOException(e)
        } finally {
            config.close()
            cache.remove(file)
        }
    }

    companion object {
        fun worldsShareServerConfigs() = VSConfigEdits.folders.shared != null

        // The worlds on this machine from most recently played, then the defaults for new worlds.
        fun load(mc: Minecraft): CompletableFuture<List<ServerConfigTarget>> {
            VSConfigEdits.folders.shared?.let { shared ->
                val all = Component.translatable("valkyrienskies.config.world.all")
                return CompletableFuture.completedFuture(listOf(ServerConfigTarget("*", all, shared, false, Component.empty())))
            }
            val defaults = VSConfigEdits.folders.defaults
            val newWorlds = ServerConfigTarget("+", Component.translatable("valkyrienskies.config.world.new"),
                defaults, false, Component.translatable("valkyrienskies.config.world.note.defaults"))
            val source = mc.levelSource
            val candidates = try {
                source.findLevelCandidates()
            } catch (_: Exception) {
                return CompletableFuture.completedFuture(listOf(newWorlds))
            }
            return source.loadLevelSummaries(candidates).thenApply { summaries ->
                summaries.sortedByDescending { it.lastPlayed }.map { summary ->
                    val world = source.baseDir.resolve(summary.levelId)
                    val dir = world.resolve("serverconfig")
                    val busy = sessionHeld(world.resolve("session.lock"))
                    val unreadable = !readable(dir)
                    val note = when {
                        busy -> Component.translatable("valkyrienskies.config.world.note.busy")
                        unreadable -> Component.translatable("valkyrienskies.config.world.note.unreadable")
                        freshAt(dir) -> Component.translatable("valkyrienskies.config.world.note.fresh")
                        else -> Component.literal(played(summary.lastPlayed))
                    }
                    val icon = world.resolve("icon.png").takeIf { Files.isRegularFile(it) }
                    ServerConfigTarget(summary.levelId, Component.literal(summary.levelName), dir, busy || unreadable, note, icon, defaults)
                } + newWorlds
            }.exceptionally { listOf(newWorlds) }
        }

        private fun readable(dir: Path) = VSConfigEdits.serverFiles().all { file ->
            val path = dir.resolve(file.fileName!!)
            !Files.exists(path) || CommentedFileConfig.of(path).let { config ->
                try {
                    config.load()
                    true
                } catch (_: ParsingException) {
                    false
                } finally {
                    config.close()
                }
            }
        }

        private fun freshAt(dir: Path) = VSConfigEdits.serverFiles().none { Files.exists(dir.resolve(it.fileName!!)) }

        // Whether another game holds the world's session lock as it does while the world is open.
        private fun sessionHeld(lock: Path): Boolean {
            if (!Files.exists(lock)) return false
            return try {
                FileChannel.open(lock, StandardOpenOption.WRITE).use { channel ->
                    val held = channel.tryLock() ?: return true
                    held.release()
                    false
                }
            } catch (_: OverlappingFileLockException) {
                true
            } catch (_: IOException) {
                false
            }
        }

        private fun played(millis: Long): String {
            val date = java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
            val today = LocalDate.now()
            return when (date) {
                today -> Component.translatable("valkyrienskies.config.world.note.today").string
                today.minusDays(1) -> Component.translatable("valkyrienskies.config.world.note.yesterday").string
                else -> Component.translatable("valkyrienskies.config.world.note.played", date.format(DateTimeFormatter.ofPattern("MMM d"))).string
            }
        }
    }
}
