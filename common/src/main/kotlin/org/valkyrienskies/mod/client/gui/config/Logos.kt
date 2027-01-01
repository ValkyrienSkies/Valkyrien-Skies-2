package org.valkyrienskies.mod.client.gui.config

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection
import net.minecraft.resources.ResourceLocation
import org.valkyrienskies.mod.api.config.VSConfigMod
import org.valkyrienskies.mod.common.config.VSConfigEdits

/**
 * A mods' logos in the config screen: a registered logo's layers or the mod's own icon. Textures animate as vanilla
 * animates block textures.
 */
internal object Logos {

    private class Sheet(val width: Int, val height: Int, val frameW: Int, val frameH: Int, val frames: List<Pair<Int, Int>>) {
        private val length = frames.sumOf { it.second }

        fun frameAt(ticks: Long): Int {
            if (frames.size <= 1 || length == 0) return 0
            var t = (ticks % length).toInt()
            for ((index, time) in frames) {
                if (t < time) return index
                t -= time
            }
            return frames.last().first
        }
    }

    private val UNKNOWN = ResourceLocation("textures/misc/unknown_pack.png")

    private val sheets = HashMap<ResourceLocation, Sheet?>()
    private val icons = HashMap<String, ResourceLocation?>()
    private val masks = HashMap<ResourceLocation, ResourceLocation?>()

    private fun sheet(texture: ResourceLocation): Sheet? = sheets.getOrPut(texture) {
        val resource = Minecraft.getInstance().resourceManager.getResource(texture).orElse(null) ?: return@getOrPut null
        val (w, h) = resource.open().use { NativeImage.read(it) }.use { it.width to it.height }
        val animation = resource.metadata().getSection(AnimationMetadataSection.SERIALIZER).orElse(AnimationMetadataSection.EMPTY)
        val size = animation.calculateFrameSize(w, h)
        val frames = ArrayList<Pair<Int, Int>>()
        if (animation != AnimationMetadataSection.EMPTY) animation.forEachFrame { index, time -> frames += index to time }
        if (frames.isEmpty()) for (i in 0 until h / size.height()) frames += i to animation.defaultFrameTime
        Sheet(w, h, size.width(), size.height(), frames)
    }

    // Draws [texture] as large as fits in a [size] × [size] square. 
    // An animated texture shows its current frame, or its first if [animate] is false.
    fun draw(g: GuiGraphics, texture: ResourceLocation, x: Int, y: Int, size: Int, animate: Boolean = true) {
        val sheet = sheet(texture) ?: return
        val frame = if (animate) sheet.frameAt(Util.getMillis() / 50) else 0
        RenderSystem.enableBlend()
        val longest = maxOf(sheet.frameW, sheet.frameH)
        val w = size * sheet.frameW / longest
        val h = size * sheet.frameH / longest
        g.blit(texture, x + (size - w) / 2, y + (size - h) / 2, w, h, 0f, (frame * sheet.frameH).toFloat(),
            sheet.frameW, sheet.frameH, sheet.width, sheet.height)
    }

    // [mod]'s registered logo or mod icon where it registered none.
    fun draw(g: GuiGraphics, mod: VSConfigMod, x: Int, y: Int, size: Int, animate: Boolean = true) {
        val logo = mod.logo
        if (logo == null) {
            draw(g, icon(mod) ?: UNKNOWN, x, y, size, animate)
            return
        }
        for (layer in listOfNotNull(logo.behind, logo.texture, logo.front)) draw(g, layer, x, y, size, animate)
    }

    // The texture the intro outlines for [mod]: its registered logo else its icon else vanilla's unknown pack icon.
    fun introTexture(mod: VSConfigMod): ResourceLocation = mod.logo?.texture ?: icon(mod) ?: UNKNOWN

    private fun icon(mod: VSConfigMod): ResourceLocation? = icons.getOrPut(mod.modId) {
        val image = try {
            VSConfigEdits.modIcons(mod.modId)?.use { NativeImage.read(it) }
        } catch (_: Exception) {
            null
        } ?: return@getOrPut null
        Minecraft.getInstance().textureManager.register("valkyrienskies_config_icon_${mod.modId}", DynamicTexture(image))
            .also { sheets[it] = Sheet(image.width, image.height, image.width, image.height, emptyList()) }
    }

    // [texture]'s first frame as a white silhouette, centred in a square.
    fun mask(texture: ResourceLocation): ResourceLocation? = masks.getOrPut(texture) {
        val sheet = sheet(texture) ?: return@getOrPut null
        val mc = Minecraft.getInstance()
        val icon = (mc.textureManager.getTexture(texture, null) as? DynamicTexture)?.pixels
        val image = icon ?: mc.resourceManager.getResource(texture).orElse(null)?.open()?.use { NativeImage.read(it) }
            ?: return@getOrPut null
        val side = maxOf(sheet.frameW, sheet.frameH)
        val left = (side - sheet.frameW) / 2
        val top = (side - sheet.frameH) / 2
        val mask = NativeImage(side, side, true)
        for (y in 0 until sheet.frameH) for (x in 0 until sheet.frameW) {
            mask.setPixelRGBA(left + x, top + y, image.getPixelRGBA(x, y) and 0xFF000000.toInt() or 0xFFFFFF)
        }
        if (icon == null) image.close()
        mc.textureManager.register("valkyrienskies_config_mask", DynamicTexture(mask))
    }
}
