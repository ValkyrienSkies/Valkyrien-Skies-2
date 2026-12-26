package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.internal.ships.VsiServerShip

data class ShipModelOffset(val x: Int = 0, val y: Int = 0, val z: Int = 0) {
    companion object {
        fun of(ship: ServerShip?): ShipModelOffset? = when (ship) {
            is LoadedServerShip -> ship.getAttachment(ShipModelOffset::class.java)
            is VsiServerShip -> ship.getAttachmentBeforeLoad(ShipModelOffset::class.java)
            else -> null
        }

        @JvmStatic
        fun shiftHeight(ship: ServerShip, offsetY: Int) {
            if (offsetY == 0) return
            val current = of(ship) ?: ShipModelOffset()
            (ship as VsiServerShip).setAttachmentBeforeLoad(current.copy(y = current.y - offsetY))
        }

        fun forMove(ship: ServerShip?, from: BlockPos, to: BlockPos): ShipModelOffset {
            val parent = of(ship)
            return ShipModelOffset(
                from.x - to.x + (parent?.x ?: 0),
                from.y - to.y + (parent?.y ?: 0),
                from.z - to.z + (parent?.z ?: 0)
            )
        }
    }
}
