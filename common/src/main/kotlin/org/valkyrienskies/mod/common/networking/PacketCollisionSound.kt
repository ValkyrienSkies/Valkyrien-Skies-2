package org.valkyrienskies.mod.common.networking

import org.valkyrienskies.core.impl.networking.simple.SimplePacket

data class PacketCollisionSound(val sound: String, val x: Double, val y: Double, val z: Double, val volume: Float, val pitch: Float) : SimplePacket
