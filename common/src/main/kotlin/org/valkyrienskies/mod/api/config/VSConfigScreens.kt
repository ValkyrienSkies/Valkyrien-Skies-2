package org.valkyrienskies.mod.api.config

import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraftforge.common.ForgeConfigSpec
import net.minecraftforge.fml.config.ModConfig
import org.valkyrienskies.core.internal.config.VsiConfigModel
import org.valkyrienskies.mod.common.ValkyrienSkiesMod

/**
 * Config files of Valkyrien Skies and its addons. Each mod registers once
 * from common setup on both sides. To open the screen on your mod, construct
 * `org.valkyrienskies.mod.client.gui.config.VSConfigScreen(parent, modId)` from your config-screen hook.
 */
object VSConfigScreens {

    private val registered = LinkedHashMap<String, VSConfigMod>()

    /** Registered mods in registration order with Valkyrien Skies first. */
    val mods: List<VSConfigMod>
        @Synchronized get() = registered.values.sortedBy { it.modId != ValkyrienSkiesMod.MOD_ID }

    @JvmStatic
    @Synchronized
    fun register(mod: VSConfigMod) {
        require(mod.modId !in registered) { "${mod.modId} already registered its config files" }
        mod.files.forEach { it.mod = mod }
        registered[mod.modId] = mod
    }

    @Synchronized
    fun mod(modId: String): VSConfigMod? = registered[modId]

    /** The file named by a `modId/fileId` reference as edits carry it between server and client. */
    @Synchronized
    fun file(reference: String): VSConfigFile? {
        val (modId, fileId) = reference.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
        return registered[modId]?.files?.firstOrNull { it.id == fileId }
    }
}

class VSConfigMod @JvmOverloads constructor(
    val modId: String,
    val name: Component,
    val files: List<VSConfigFile>,
    val logo: VSConfigLogo? = null,
)

/**
 * One registered config file. A [model] built with [VSConfigApi.buildVSConfigModel] is kept in step with each edit.
 * [fileName] is the name the file is registered under. Without a [label] the screen shows the translation of
 * `<modId>.config.tab.<id>`.
 */
class VSConfigFile @JvmOverloads constructor(
    val id: String,
    val type: ModConfig.Type,
    val spec: ForgeConfigSpec,
    val model: VsiConfigModel? = null,
    val fileName: String? = null,
    label: Component? = null,
) {
    lateinit var mod: VSConfigMod
        internal set

    val label: Component by lazy { label ?: Component.translatable("${mod.modId}.config.tab.$id") }

    val reference get() = "${mod.modId}/$id"
}

/**
 * A logo [texture] with optional layers drawn [behind] and in [front] of it. Each can be animated as vanilla
 * animates block textures i.e frames stacked top to bottom and a `.png.mcmeta` with an `animation` section. The intro
 * outlines [texture]'s opaque pixels.
 */
class VSConfigLogo @JvmOverloads constructor(
    val texture: ResourceLocation,
    val behind: ResourceLocation? = null,
    val front: ResourceLocation? = null,
)
