package org.valkyrienskies.mod.client.gui.config

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import kotlin.math.ceil

/**
 * A screen drawn at the GUI scale stepped down to the largest whole-pixel scale at which a [minW] × [minH] layout
 * still fits the window so large GUI scales don't overflow. [width] and [height] are in the screen's own units.
 */
abstract class ScaledScreen(title: Component, private val minW: Int, private val minH: Int) : Screen(title) {

    protected var scale = 1f
        private set

    protected fun fit() {
        val window = minecraft!!.window
        val gui = window.guiScale
        val pixels = maxOf(1, minOf(gui.toInt(), window.width / minW, window.height / minH))
        scale = (pixels / gui).toFloat()
        width = ceil(window.width / pixels.toDouble()).toInt()
        height = ceil(window.height / pixels.toDouble()).toInt()
    }

    final override fun render(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        g.pose().pushPose()
        g.pose().scale(scale, scale, 1f)
        renderScaled(g, (mouseX / scale).toInt(), (mouseY / scale).toInt(), partialTick)
        g.pose().popPose()
    }

    protected abstract fun renderScaled(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float)

    protected fun renderWidgets(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) =
        super.render(g, mouseX, mouseY, partialTick)

    protected fun scissor(g: GuiGraphics, x0: Int, y0: Int, x1: Int, y1: Int) =
        g.enableScissor((x0 * scale).toInt(), (y0 * scale).toInt(), ceil(x1 * scale).toInt(), ceil(y1 * scale).toInt())

    final override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int) = clicked(mouseX / scale, mouseY / scale, button)

    protected open fun clicked(mouseX: Double, mouseY: Double, button: Int) = super.mouseClicked(mouseX, mouseY, button)

    final override fun mouseScrolled(mouseX: Double, mouseY: Double, delta: Double) = scrolled(mouseX / scale, mouseY / scale, delta)

    protected open fun scrolled(mouseX: Double, mouseY: Double, delta: Double) = super.mouseScrolled(mouseX, mouseY, delta)

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int) =
        super.mouseReleased(mouseX / scale, mouseY / scale, button)

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double) =
        super.mouseDragged(mouseX / scale, mouseY / scale, button, dragX / scale, dragY / scale)

    override fun mouseMoved(mouseX: Double, mouseY: Double) = super.mouseMoved(mouseX / scale, mouseY / scale)
}
