package org.valkyrienskies.mod.client.gui.config

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SoundInstance

/**
 * Plays once per launch, on the first config screen shown. 
 * The logo's outline glows while the page fades in over [LENGTH] seconds.
 */
internal object Intro {
    private const val LENGTH = 2.45f
    private const val COLOUR_DELAY = 1.176f

    private var played = false
    private var start = 0L
    private var music: SoundInstance? = null

    fun begin() {
        if (played) return
        played = true
        start = Util.getMillis()
        music = UiSound.INTRO.play()
    }

    fun skip() {
        start = 0L
        music?.let { Minecraft.getInstance().soundManager.stop(it) }
    }

    private val seconds get() = if (start == 0L) LENGTH else (Util.getMillis() - start) / 1000f

    val running get() = seconds < LENGTH

    val progress get() = (seconds / LENGTH).coerceIn(0f, 1f)

    val colour get() = if (!running) 1f else ease(((seconds - COLOUR_DELAY) / (LENGTH - COLOUR_DELAY)).coerceIn(0f, 1f))

    private fun bezier(u: Float, p1: Float, p2: Float) =
        3 * (1 - u) * (1 - u) * u * p1 + 3 * (1 - u) * u * u * p2 + u * u * u

    fun ease(x: Float): Float {
        var lo = 0f
        var hi = 1f
        repeat(20) { val mid = (lo + hi) / 2; if (bezier(mid, 0.25f, 0.25f) < x) lo = mid else hi = mid }
        return bezier((lo + hi) / 2, 0.1f, 1f)
    }
}
