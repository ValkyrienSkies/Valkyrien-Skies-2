package org.valkyrienskies.mod.common.networking

import org.valkyrienskies.core.impl.networking.simple.SimplePacket

/** A player's corrected position, in the frame of the ship its move went into, and in the world for a client that dropped the ship. */
data class PacketShipCorrection(val shipID: Long, val x: Double, val y: Double, val z: Double, val vehicleID: Int,
    val worldX: Double, val worldY: Double, val worldZ: Double): SimplePacket
