package org.valkyrienskies.mod.common.util

import org.valkyrienskies.core.api.attachment.getOrPutAttachment
import org.valkyrienskies.core.api.ships.LoadedServerShip

internal fun LoadedServerShip.splitSettings() = getOrPutAttachment { SplittingDisablerAttachment(true) }

data class SplittingDisablerAttachment(private var splitt: Boolean) {
    @Transient
    private var holds = 0

    internal val isBusy get() = holds > 0

    internal fun hold(): AutoCloseable {
        holds++
        var released = false
        return AutoCloseable {
            if (!released) {
                released = true
                holds--
            }
        }
    }

    fun enableSplitting() {
        splitt = true
    }

    fun disableSplitting() {
        splitt = false
    }

    fun canSplit(): Boolean = splitt && !isBusy
}
