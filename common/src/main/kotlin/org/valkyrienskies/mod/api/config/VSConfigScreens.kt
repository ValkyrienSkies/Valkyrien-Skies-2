package org.valkyrienskies.mod.api.config

import net.minecraftforge.common.ForgeConfigSpec
import net.minecraftforge.fml.config.ModConfig
import org.valkyrienskies.core.internal.config.VsiConfigModel

/** Config files of Valkyrien Skies and its addons. Each mod registers once from common setup on both sides. */
object VSConfigScreens {

    private val registered = LinkedHashMap<String, VSConfigMod>()

    @JvmStatic
    @Synchronized
    fun register(mod: VSConfigMod) {
        require(mod.modId !in registered) { "${mod.modId} already registered its config files" }
        mod.files.forEach { it.mod = mod }
        registered[mod.modId] = mod
    }

    /** The file named by a `modId/fileId` reference as edits carry it between server and client. */
    @Synchronized
    fun file(reference: String): VSConfigFile? {
        val (modId, fileId) = reference.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
        return registered[modId]?.files?.firstOrNull { it.id == fileId }
    }
}

class VSConfigMod(val modId: String, val files: List<VSConfigFile>)

/** One registered config file. A [model] built with [VSConfigApi.buildVSConfigModel] is kept in step with each edit. */
class VSConfigFile @JvmOverloads constructor(
    val id: String,
    val type: ModConfig.Type,
    val spec: ForgeConfigSpec,
    val model: VsiConfigModel? = null,
) {
    lateinit var mod: VSConfigMod
        internal set

    val reference get() = "${mod.modId}/$id"
}
