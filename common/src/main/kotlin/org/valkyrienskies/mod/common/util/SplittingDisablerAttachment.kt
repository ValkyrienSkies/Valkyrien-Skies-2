package org.valkyrienskies.mod.common.util

import com.fasterxml.jackson.annotation.JsonInclude
import net.minecraft.core.BlockPos
import org.valkyrienskies.core.api.attachment.getOrPutAttachment
import org.valkyrienskies.core.api.ships.LoadedServerShip

internal fun LoadedServerShip.splitSettings() = getOrPutAttachment { SplittingDisablerAttachment(true) }

data class SplittingDisablerAttachment(private var splitt: Boolean) {
    @field:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    internal var recheckOnLoad = false
        private set

    @Transient
    private var holds = 0

    @Transient
    internal var retainedBlock: BlockPos? = null
        private set

    fun retainOnSplit(block: BlockPos): AutoCloseable {
        val anchor = BlockPos(block.x, block.y, block.z)
        retainedBlock = anchor
        return AutoCloseable {
            if (retainedBlock === anchor) retainedBlock = null
        }
    }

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
        recheckOnLoad = false
    }

    internal fun requestRecheck() {
        recheckOnLoad = splitt
    }

    internal fun completeRecheck() {
        recheckOnLoad = false
    }

    fun canSplit(): Boolean = splitt && !isBusy
}
