package org.valkyrienskies.mod.client

import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece

class ShipParticleState(ship: ClientShip, @JvmField var piece: ShipPhysicalPiece?) {
    @JvmField val shipId: Long = ship.id

    @JvmField val offset = Vector3d()
    @JvmField val lastOffset = Vector3d()

    @JvmField val velocity = Vector3d()
    @JvmField val air = Vector3d()

    @JvmField val onShip = Vector3d()
    @JvmField val onShipOld = Vector3d()
    @JvmField val spawnOnShip = Vector3d()
    @JvmField val tickStart = Vector3d()

    @JvmField var windDriftX = 0.0
    @JvmField var windDriftZ = 0.0

    @JvmField var landed = false

    @JvmField val savedPos = Vector3d()
    @JvmField val savedOld = Vector3d()
}
