package org.valkyrienskies.mod.client.gui.config

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.math.Axis
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.navigation.CommonInputs
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.SoundManager
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.minecraft.util.FastColor
import net.minecraft.util.Mth
import org.valkyrienskies.mod.api.config.VSConfigMod
import org.valkyrienskies.mod.common.ValkyrienSkiesMod

/**
 * The config screen's colours, textures and stepped corners in GUI pixels. 
 * Corner tables list each row's inset from the box edge from the top row down.
 * evil layout code
 */
internal object Style {
    const val TEXT = 0xFFEDF2FB.toInt()
    const val MUTED = 0xFFB1BDCF.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val ACCENT = 0xFF91C8F5.toInt()
    const val PLACEHOLDER = 0xFF9EABBE.toInt()
    const val INVALID = 0xFFFF5555.toInt() // vanilla red
    const val CONTROL_EDGE = 0xFF3A3F49.toInt()
    const val CONTROL_FILL = 0xFF2A2D34.toInt()
    const val CONTROL_HOVER = 0xFF464D54.toInt()
    const val THUMB_ON = 0xFF202329.toInt()
    const val SLIDER_TRACK = 0xFF585E69.toInt()
    const val CARD_EDGE = 0xFF526071.toInt()
    const val CARD_FILL = 0xC7202329.toInt()
    const val POPOVER_FILL = 0xFA202329.toInt()
    const val MENU_HIGHLIGHT = 0x29D8F3FF
    const val BADGE_TEXT = 0xFFFFE7A6.toInt()
    const val BADGE_FILL = 0xFF594319.toInt()
    const val CHIP_TEXT = 0xFF78DCFF.toInt()
    const val CHIP_EDGE = 0x7A78DCFF
    const val CHIP_FILL = 0xF136414A.toInt()
    const val SCRIM = 0x8C101217.toInt()
    const val WOOD_RIM = 0xFF30171F.toInt()
    const val WOOD_FILL = 0xFF180C10.toInt()
    const val WOOD_HOVER_FILL = 0xFF321B22.toInt()
    const val WOOD_TEXT = 0xFFEDF2FB.toInt()
    const val WOOD_TEXT_SHADOW = 0xFF1B0C11.toInt()
    const val CREAM = 0xFFFFF9EC.toInt()
    const val INTRO_TEXT = 0xFFFFF7DC.toInt()
    const val INTRO_GLOW = 0x8073D7FF.toInt()

    /**
     * The intro's progress. At 0 the screen draws as [Intro.INTRO_TEXT] line art on black and at 1 in its own
     * colours. Frames and text pass through [lit] and fills through [dark]. Textures fade up from black.
     */
    val intro get() = Intro.colour

    fun lit(color: Int) = intro.let { if (it >= 1f) color else FastColor.ARGB32.lerp(it, INTRO_TEXT, color) }
    fun dark(color: Int) = intro.let { if (it >= 1f) color else FastColor.ARGB32.lerp(it, 0xFF000000.toInt(), color) }


    private fun tex(name: String) = ResourceLocation(ValkyrienSkiesMod.MOD_ID, "textures/gui/config/$name.png")
    val WALL = tex("wall")
    val WALL_LIGHT = tex("wall_light")
    val CLOUDS = tex("clouds")

    // The width wood textures are drawn at
    const val TILE = 72

    // The hero's cloud tile, which moves two tiles left and one down every 36 s in whole pixels
    private const val CLOUD_TILE = 145
    private const val CLOUD_PERIOD_MS = 36_000L

    val CARD_OUTER = intArrayOf(10, 8, 6, 5, 4, 3, 2, 2, 1, 1)
    val CARD_INNER = intArrayOf(8, 6, 4, 3, 2, 2, 1, 1)
    val HERO_OUTER = intArrayOf(9, 7, 5, 4, 3, 2, 2, 1, 1)
    val HERO_INNER = intArrayOf(7, 5, 3, 2, 2, 1, 1)
    val POPOVER_OUTER = intArrayOf(5, 3, 2, 1, 1)
    val POPOVER_INNER = intArrayOf(4, 2, 1, 1)
    val CONTROL_OUTER = intArrayOf(4, 2, 1, 1)
    val CONTROL_INNER = intArrayOf(3, 1, 1)
    val SMALL = intArrayOf(2, 1)
    val TINY = intArrayOf(1)

    fun tile(g: GuiGraphics, texture: ResourceLocation, x: Int, y: Int, w: Int, h: Int, size: Int = TILE, u: Int = x, v: Int = y) {
        if (w <= 0 || h <= 0) return
        val c = RenderSystem.getShaderColor().clone()
        if (intro < 1f) g.setColor(c[0] * intro, c[1] * intro, c[2] * intro, c[3])
        g.blit(texture, x, y, u.toFloat(), v.toFloat(), w, h, size, size)
        g.setColor(c[0], c[1], c[2], c[3])
    }

    // The inset of row [row] of an [h]-tall box with [corner]'s stepped corners.
    private fun inset(corner: IntArray, h: Int, row: Int): Int {
        val rows = minOf(corner.size, h / 2)
        return when {
            row < rows -> corner[row]
            h - 1 - row < rows -> corner[h - 1 - row]
            else -> 0
        }
    }

    // Fills a box whose corners step in by [corner]'s row insets, mirrored at the bottom.
    fun stepped(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, corner: IntArray, color: Int) {
        if (w <= 0 || h <= 0) return
        val rows = minOf(corner.size, h / 2)
        for (i in 0 until rows) {
            g.fill(x + corner[i], y + i, x + w - corner[i], y + i + 1, color)
            g.fill(x + corner[i], y + h - 1 - i, x + w - corner[i], y + h - i, color)
        }
        g.fill(x, y + rows, x + w, y + h - rows, color)
    }

    // A control box (button, field, select, settings row) with a 1 px [edge] around [fill] and 4 px corners
    fun control(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, edge: Int = CONTROL_EDGE, fill: Int = CONTROL_FILL) {
        stepped(g, x, y, w, h, CONTROL_OUTER, lit(edge))
        stepped(g, x + 1, y + 1, w - 2, h - 2, CONTROL_INNER, dark(fill))
    }

    // A 2 px slate outline around a dark fill with 10 px corners
    fun card(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        RenderSystem.enableBlend()
        stepped(g, x, y, w, h, CARD_OUTER, lit(CARD_EDGE))
        stepped(g, x + 2, y + 2, w - 4, h - 4, CARD_INNER, dark(CARD_FILL))
    }

    // The panel behind dropdowns, search and dialogs
    fun popover(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        RenderSystem.enableBlend()
        stepped(g, x, y, w, h, POPOVER_OUTER, lit(CONTROL_EDGE))
        stepped(g, x + 1, y + 1, w - 2, h - 2, POPOVER_INNER, dark(POPOVER_FILL))
    }

    fun chip(g: GuiGraphics, font: Font, text: String, x: Int, y: Int): Int {
        val w = font.width(text) + 10
        RenderSystem.enableBlend()
        control(g, x, y, w, 14, CHIP_EDGE, CHIP_FILL)
        g.drawString(font, text, x + 5, y + 3, lit(CHIP_TEXT), false)
        return w
    }

    fun badge(g: GuiGraphics, font: Font, text: String, x: Int, y: Int): Int {
        val w = font.width(text) + 6
        g.fill(x, y, x + w, y + 10, dark(BADGE_FILL))
        g.drawString(font, text, x + 3, y + 1, lit(BADGE_TEXT), false)
        return w
    }

    // Shading of the sidebar and the rail with a dark band inside the top and a faint light one at the bottom
    fun innerShade(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        RenderSystem.enableBlend()
        g.fill(x, y, x + w, y + 4, dark(0x472A1718))
        g.fill(x, y + h - 4, x + w, y + h, dark(0x14FFF4DC))
    }

    // The sidebar's cream with the striped wall texture
    fun cream(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        g.fill(x, y, x + w, y + h, dark(CREAM))
        tile(g, WALL_LIGHT, x, y, w, h)
        innerShade(g, x, y, w, h)
    }

    // The wall under a dark gradient
    fun rail(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        tile(g, WALL, x, y, w, h)
        RenderSystem.enableBlend()
        g.fillGradient(x, y, x + w, y + h, dark(0xBD14151A.toInt()), dark(0xD1201619.toInt()))
        innerShade(g, x, y, w, h)
    }

    // Wood with rim, wall texture and bevel. [pressed] sinks the bevel.
    fun wood(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, hover: Boolean, pressed: Boolean) {
        g.fill(x, y, x + w, y + h, lit(if (hover || pressed) ACCENT else WOOD_RIM))
        val ix = x + 1; val iy = y + 1; val iw = w - 2; val ih = h - 2
        g.fill(ix, iy, ix + iw, iy + ih, dark(if (hover) WOOD_HOVER_FILL else WOOD_FILL))
        tile(g, WALL, ix, iy, iw, ih)
        if (pressed) {
            g.fill(ix, iy, ix + iw, iy + 1, dark(0xFF3D1D24.toInt()))
            g.fill(ix, iy, ix + 1, iy + ih, dark(0xFF3D1D24.toInt()))
            g.fill(ix + iw - 1, iy, ix + iw, iy + ih, dark(0xFF3D1D24.toInt()))
            g.fill(ix, iy + ih - 1, ix + iw, iy + ih, dark(0xFF241015.toInt()))
        } else {
            g.fill(ix, iy + ih - 4, ix + iw, iy + ih, dark(0xFF4D252C.toInt()))
            g.fill(ix, iy + ih - 3, ix + iw, iy + ih, dark(0xFF241015.toInt()))
            g.fill(ix, iy, ix + iw, iy + 1, dark(0xFF9B6867.toInt()))
            g.fill(ix, iy + 1, ix + 1, iy + ih - 3, dark(0xFF805052.toInt()))
            g.fill(ix + iw - 1, iy + 1, ix + iw, iy + ih - 3, dark(0xFF3D1D24.toInt()))
        }
    }

    // Wood button text with a 1 px dark text shadow
    fun woodLabel(g: GuiGraphics, font: Font, text: String, cx: Int, y: Int) {
        val x = cx - font.width(text) / 2
        g.drawString(font, text, x, y + 1, dark(WOOD_TEXT_SHADOW), false)
        g.drawString(font, text, x, y, lit(WOOD_TEXT), false)
    }

    fun sky(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        g.fillGradient(x, y, x + w, y + h / 2, dark(0xFF86DDFF.toInt()), dark(0xFF58C7EE.toInt()))
        g.fillGradient(x, y + h / 2, x + w, y + h, dark(0xFF58C7EE.toInt()), dark(0xFF2492C8.toInt()))
        val phase = (System.currentTimeMillis() % CLOUD_PERIOD_MS) / CLOUD_PERIOD_MS.toFloat()
        RenderSystem.enableBlend()
        g.setColor(1f, 1f, 1f, 0.62f)
        tile(g, CLOUDS, x, y, w, h, CLOUD_TILE, (phase * 2 * CLOUD_TILE).toInt(), -(phase * CLOUD_TILE).toInt())
        g.setColor(1f, 1f, 1f, 1f)
        RenderSystem.disableBlend()
    }

    // A translucent cream rim around a maroon-washed wall panel that darkens below the title
    fun heroPanel(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, split: Int) {
        RenderSystem.enableBlend()
        stepped(g, x, y, w, h, HERO_OUTER, lit(0x7AFFE8B7))
        val ix = x + 2; val iy = y + 2; val iw = w - 4; val ih = h - 4
        for (row in 0 until ih) {
            val n = inset(HERO_INNER, ih, row)
            tile(g, WALL, ix + n, iy + row, iw - 2 * n, 1)
            g.fill(ix + n, iy + row, ix + iw - n, iy + row + 1, dark(if (row < split) 0xC2642832.toInt() else 0xD12A1718.toInt()))
        }
    }

    // A world's thumbnail in a 1 px dark frame as the world list frames it.
    fun thumbnail(g: GuiGraphics, texture: ResourceLocation, x: Int, y: Int, size: Int) {
        g.fill(x - 1, y - 1, x + size + 1, y + size + 1, dark(WOOD_TEXT_SHADOW))
        RenderSystem.enableBlend()
        g.setColor(intro, intro, intro, 1f)
        g.blit(texture, x, y, 0f, 0f, size, size, size, size)
        g.setColor(1f, 1f, 1f, 1f)
    }

    // A white 24 px icon drawn 12 px wide in [color]
    fun icon(g: GuiGraphics, texture: ResourceLocation, x: Int, y: Int, color: Int) {
        val shader = RenderSystem.getShaderColor().clone()
        val c = lit(color)
        g.setColor(FastColor.ARGB32.red(c) / 255f, FastColor.ARGB32.green(c) / 255f, FastColor.ARGB32.blue(c) / 255f, FastColor.ARGB32.alpha(c) / 255f)
        RenderSystem.enableBlend()
        g.blit(texture, x, y, 12, 12, 0f, 0f, 24, 24, 24, 24)
        g.setColor(shader[0], shader[1], shader[2], shader[3])
    }

    val ICON_SEARCH = tex("search")
    val ICON_CARET = tex("caret")
    val ICON_CHECK = tex("check")
    val ICON_CHEVRON = tex("chevron")

    // [text] cut to [width] with an ellipsis.
    fun fit(font: Font, text: String, width: Int): String =
        if (font.width(text) <= width) text else font.plainSubstrByWidth(text, maxOf(0, width - font.width("..."))) + "..."
}

// The screen's UI sounds at volume 0.28 for the hover tick and 0.55 for the rest
internal enum class UiSound(path: String, private val volume: Float) {
    HOVER("ui.config.hover", 0.28f),
    HEADER("ui.config.header", 0.55f),
    OPTION("ui.config.option", 0.55f),
    FAIL("ui.config.fail", 0.55f),
    INTRO("ui.config.intro", 0.55f),
    SELECT("ui.config.select", 0.55f),
    SUBMIT("ui.config.submit", 0.55f);

    private val event = SoundEvent.createVariableRangeEvent(ResourceLocation(ValkyrienSkiesMod.MOD_ID, path))

    fun play(): SoundInstance = SimpleSoundInstance.forUI(event, 1f, volume).also { Minecraft.getInstance().soundManager.play(it) }
}

// A widget that ticks on hover and plays [sound] on press instead of vanilla's click
internal abstract class VsWidget(x: Int, y: Int, w: Int, h: Int, message: Component, private val sound: UiSound? = UiSound.SELECT) :
    AbstractWidget(x, y, w, h, message) {

    // Null until the first frame so a widget created under the pointer (after a click rebuilds it) stays silent.
    private var wasHovered: Boolean? = null

    override fun renderWidget(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        if (isHovered() && wasHovered == false && active) UiSound.HOVER.play()
        wasHovered = isHovered()
        RenderSystem.enableBlend()
        if (!active) g.setColor(0.6f, 0.6f, 0.6f, 0.6f)
        draw(g, mouseX, mouseY)
        g.setColor(1f, 1f, 1f, 1f)
    }

    abstract fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int)

    // Enter and space press it as they do vanilla's buttons.
    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (!active || !visible || !CommonInputs.selected(keyCode)) return false
        playDownSound(Minecraft.getInstance().soundManager)
        onClick(x.toDouble(), y.toDouble())
        return true
    }

    override fun playDownSound(handler: SoundManager) {
        sound?.play()
    }

    override fun updateWidgetNarration(output: NarrationElementOutput) = defaultButtonNarrationText(output)

    protected val font: Font get() = Minecraft.getInstance().font
}

// The sidebar's wood button. [pressed] shows it held down.
internal class WoodButton(
    x: Int, y: Int, w: Int, h: Int, message: Component, private val pressed: () -> Boolean = { false },
    sound: UiSound? = UiSound.SELECT, private val onPress: () -> Unit
) : VsWidget(x, y, w, h, message, sound) {

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        val down = pressed()
        Style.wood(g, x, y, width, height, isHovered() && active, down)
        val label = Style.fit(font, message.string, width - 8)
        Style.woodLabel(g, font, label, x + width / 2, y + (height - 8) / 2 - 1 + if (down) 2 else 0)
    }

    override fun onClick(mouseX: Double, mouseY: Double) = onPress()
}

// A wood button showing a world's thumbnail and name as the world list does beside the select's caret.
internal class WorldButton(
    x: Int, y: Int, w: Int, h: Int, private val name: () -> String, private val thumb: () -> ResourceLocation,
    private val onPress: () -> Unit
) : VsWidget(x, y, w, h, Component.translatable("valkyrienskies.config.world")) {

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        Style.wood(g, x, y, width, height, isHovered() && active, false)
        val size = height - 10
        val tx = x + 5
        val ty = y + (height - size) / 2 - 1
        Style.thumbnail(g, thumb(), tx, ty, size)
        val textX = tx + size + 6
        val textY = y + (height - 8) / 2 - 1
        val label = Style.fit(font, name(), x + width - 4 - 12 - 4 - textX)
        g.drawString(font, label, textX, textY + 1, Style.dark(Style.WOOD_TEXT_SHADOW), false)
        g.drawString(font, label, textX, textY, Style.lit(Style.WOOD_TEXT), false)
        Style.icon(g, Style.ICON_CARET, x + width - 4 - 12, textY - 1, Style.WOOD_TEXT)
    }

    override fun onClick(mouseX: Double, mouseY: Double) = onPress()

    override fun createNarrationMessage(): MutableComponent =
        wrapDefaultNarrationMessage(CommonComponents.optionNameValue(message, Component.literal(name())))
}

/**
 * The sidebar logo of the shown mod over a tab with the select's caret that says it opens the mod menu. With no
 * other mod to [choose][menu] it is the logo alone. The intro fades it in.
 */
internal class ModLogoButton(
    x: Int, y: Int, private val size: Int, private val menu: Boolean, private val mod: () -> VSConfigMod,
    private val onPress: () -> Unit
) : VsWidget(x, y, size, size + if (menu) 2 + CARET_H else 0, Component.translatable("valkyrienskies.config.mod")) {

    init {
        active = menu
    }

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        g.setColor(1f, 1f, 1f, Style.intro)
        Logos.draw(g, mod(), x, y, size)
        g.setColor(1f, 1f, 1f, 1f)
        if (!menu) return
        val tabX = x + (size - CARET_W) / 2
        val tabY = y + size + 2
        Style.control(g, tabX, tabY, CARET_W, CARET_H, fill = if (isHovered() && active) Style.CONTROL_HOVER else Style.CONTROL_FILL)
        Style.icon(g, Style.ICON_CARET, tabX + (CARET_W - 12) / 2, tabY + (CARET_H - 12) / 2, if (isHovered()) Style.WHITE else Style.TEXT)
    }

    override fun onClick(mouseX: Double, mouseY: Double) = onPress()

    override fun createNarrationMessage(): MutableComponent =
        wrapDefaultNarrationMessage(CommonComponents.optionNameValue(message, mod().name))

    companion object {
        const val CARET_W = 22
        const val CARET_H = 12
    }
}

internal class ControlButton(x: Int, y: Int, w: Int, h: Int, message: Component, private val onPress: () -> Unit) :
    VsWidget(x, y, w, h, message) {

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        val hot = isHovered() && active
        Style.control(g, x, y, width, height, fill = if (hot) Style.CONTROL_HOVER else Style.CONTROL_FILL)
        val s = message.string
        g.drawString(font, s, x + (width - font.width(s)) / 2, y + (height - 8) / 2, Style.lit(if (hot) Style.WHITE else Style.TEXT), false)
    }

    override fun onClick(mouseX: Double, mouseY: Double) = onPress()
}

internal class SectionToggle(
    x: Int, y: Int, message: Component, private val open: () -> Boolean, private val onPress: () -> Unit
) : VsWidget(x, y, 14 + Minecraft.getInstance().font.width(message), 12, message) {

    private var toggledAt = 0L

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        val turn = Intro.ease(((Util.getMillis() - toggledAt) / 120f).coerceIn(0f, 1f))
        val upright = if (open()) turn else 1 - turn
        g.pose().pushPose()
        g.pose().rotateAround(Axis.ZP.rotationDegrees(180f * upright), x + 6f, y + 6f, 0f)
        Style.icon(g, Style.ICON_CHEVRON, x, y, Style.MUTED)
        g.pose().popPose()
        g.drawString(font, message, x + 14, y + 2, Style.lit(Style.MUTED), false)
    }

    override fun onClick(mouseX: Double, mouseY: Double) {
        toggledAt = Util.getMillis()
        onPress()
    }
}

// A switch that is blue with a dark thumb on the right when on and hollow grey when off
internal class ToggleSwitch(x: Int, y: Int, message: Component, private val value: () -> Boolean, private val onToggle: () -> Unit) :
    VsWidget(x, y, 21, 12, message) {

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        val on = value()
        Style.control(g, x, y, width, height, if (on) Style.ACCENT else Style.MUTED, if (on) Style.ACCENT else Style.CONTROL_FILL)
        Style.stepped(g, if (on) x + width - 9 else x + 3, y + 3, 6, 6, Style.SMALL, Style.lit(if (on) Style.THUMB_ON else Style.MUTED))
    }

    override fun onClick(mouseX: Double, mouseY: Double) = onToggle()

    override fun createNarrationMessage(): MutableComponent =
        wrapDefaultNarrationMessage(CommonComponents.optionNameValue(message, CommonComponents.optionStatus(value())))
}

// A stepped grey track filled blue up to a hollow thumb with a grip line
internal class RangeSlider(
    x: Int, y: Int, w: Int, message: Component, private val min: Double, private val max: Double,
    private val value: () -> Double, private val onSet: (Double) -> Unit
) : VsWidget(x, y, w, 12, message) {

    private val step = (max - min) / 100

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        val tx = x + (((value() - min) / (max - min)).coerceIn(0.0, 1.0) * (width - THUMB_W)).toInt()
        val ty = y + (height - 6) / 2
        Style.stepped(g, x, ty, width, 6, Style.SMALL, Style.lit(Style.SLIDER_TRACK))
        Style.stepped(g, x, ty, tx - x + THUMB_W / 2, 6, Style.SMALL, Style.lit(Style.ACCENT))
        Style.stepped(g, tx, y, THUMB_W, height, Style.SMALL, Style.lit(if (isHovered() && active) Style.WHITE else Style.ACCENT))
        Style.stepped(g, tx + 1, y + 1, THUMB_W - 2, height - 2, Style.TINY, Style.dark(Style.CONTROL_FILL))
        g.fill(tx + THUMB_W / 2, y + 3, tx + THUMB_W / 2 + 1, y + height - 3, Style.lit(Style.ACCENT))
    }

    private fun setFromMouse(mouseX: Double) {
        val t = Mth.clamp((mouseX - x - THUMB_W / 2) / (width - THUMB_W), 0.0, 1.0)
        onSet(Math.round((min + t * (max - min)) / step) * step)
    }

    override fun onClick(mouseX: Double, mouseY: Double) = setFromMouse(mouseX)

    override fun onDrag(mouseX: Double, mouseY: Double, dragX: Double, dragY: Double) = setFromMouse(mouseX)

    // The arrow keys step the value as vanilla's sliders do.
    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        val sign = when (keyCode) {
            InputConstants.KEY_LEFT -> -1
            InputConstants.KEY_RIGHT -> 1
            else -> return false
        }
        onSet((value() + sign * step).coerceIn(min, max))
        return true
    }

    override fun createNarrationMessage(): MutableComponent =
        wrapDefaultNarrationMessage(CommonComponents.optionNameValue(message, Component.literal(value().toString())))

    private companion object {
        const val THUMB_W = 9
    }
}

// Shows a value and caret. A press opens the menu.
internal class SelectButton(x: Int, y: Int, w: Int, message: Component, private val value: () -> String, private val onOpen: () -> Unit) :
    VsWidget(x, y, w, 20, message) {

    override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int) {
        val hot = isHovered() && active
        Style.control(g, x, y, width, height, fill = if (hot) Style.CONTROL_HOVER else Style.CONTROL_FILL)
        val color = if (hot) Style.WHITE else Style.TEXT
        g.drawString(font, Style.fit(font, value(), width - 26), x + 6, y + 6, Style.lit(color), false)
        Style.icon(g, Style.ICON_CARET, x + width - 19, y + 4, color)
    }

    override fun onClick(mouseX: Double, mouseY: Double) = onOpen()

    override fun createNarrationMessage(): MutableComponent =
        wrapDefaultNarrationMessage(CommonComponents.optionNameValue(message, Component.literal(value())))
}
