package org.valkyrienskies.mod.common.assembly

import net.minecraft.core.BlockPos
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.ServerShip

data class ShipModelOffset(val x: Int = 0, val y: Int = 0, val z: Int = 0) {
    companion object {
        fun of(ship: ServerShip?): ShipModelOffset? =
            (ship as? LoadedServerShip)?.getAttachment(ShipModelOffset::class.java)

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
