package org.valkyrienskies.mod.common.networking

import org.joml.Vector3dc
import org.valkyrienskies.core.impl.networking.simple.SimplePacket

data class PacketCollisionSound(
    val sound: String, val position: Vector3dc, val volume: Float, val pitch: Float, val distance: Int
) : SimplePacket
