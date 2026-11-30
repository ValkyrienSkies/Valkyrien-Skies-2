package org.valkyrienskies.mod.common.networking

import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import org.joml.Quaterniond
import org.joml.Vector3d
import org.valkyrienskies.core.impl.config.VSCoreConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.EntityDragger
import org.valkyrienskies.mod.common.util.EntityDraggingInformation
import org.valkyrienskies.mod.common.util.ShipDraggingMath
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider

object ServerShipMovement {
    fun enqueue(player: ServerPlayer, packet: PacketPlayerShipMotion) {
        player.server.execute { handle(player, packet) }
    }

    fun handle(player: ServerPlayer, packet: PacketPlayerShipMotion) {
        if (player.connection.player !== player || !player.connection.isAcceptingMessages || !isValid(packet)) return
        val entity = if (packet.vehicleID == -1) {
            if (player.isPassenger) return
            player
        } else {
            player.rootVehicle.takeIf {
                it !== player && it.id == packet.vehicleID && it.controllingPassenger === player
            } ?: return
        }
        val ship = player.serverLevel().shipObjectWorld.allShips.getById(packet.shipID) ?: return
        if (ship.chunkClaimDimension != player.level().dimensionId) return
        val info = (entity as IEntityDraggingInformationProvider).draggingInformation
        val local = Vector3d(packet.x, packet.y, packet.z)
        val pieces = player.serverLevel().shipObjectWorld.allShips.getSplitPieces(ship.id)
        val piece = pieces.minByOrNull { it.shipToWorld.transformPosition(local, Vector3d()).distanceSquared(entity.x, entity.y, entity.z) }
        val position = (piece?.shipToWorld ?: ship.shipToWorld).transformPosition(local, Vector3d())
        if (!position.isFinite) return
        // The client's copy of the ship may be off by the pose tolerance; keep that error out of the world
        val claimed = Vec3(position.x - entity.x, position.y - entity.y, position.z - entity.z)
        val allowed = Entity.collideBoundingBox(entity, claimed, entity.boundingBox, entity.level(),
            entity.level().getEntityCollisions(entity, entity.boundingBox.expandTowards(claimed)))
        val tolerance = VSCoreConfig.SERVER.network.shipPoseTolerance
        if (allowed.distanceToSqr(claimed) <= tolerance * tolerance) position.set(entity.x + allowed.x, entity.y + allowed.y, entity.z + allowed.z)
        val rotation = piece?.shipToWorld?.getUnnormalizedRotation(Quaterniond()) ?: ship.transform.shipToWorldRotation
        val yaw = ShipDraggingMath.yawToWorld(rotation, packet.yRot).toFloat()
        info.handlingClientMovement = true
        try {
            if (packet.vehicleID == -1) {
                player.connection.handleMovePlayer(ServerboundMovePlayerPacket.PosRot(
                    position.x, position.y, position.z, yaw, packet.xRot, packet.onGround
                ))
            } else {
                val buffer = FriendlyByteBuf(Unpooled.buffer())
                try {
                    buffer.writeDouble(position.x).writeDouble(position.y).writeDouble(position.z)
                    buffer.writeFloat(yaw).writeFloat(packet.xRot)
                    player.connection.handleMoveVehicle(ServerboundMoveVehiclePacket(buffer))
                } finally {
                    buffer.release()
                }
            }
        } finally {
            info.handlingClientMovement = false
        }
        if (position.distanceSquared(entity.x, entity.y, entity.z) < 1e-8) {
            info.applyNetworkShip(ship.id, packet.ticksSinceContact)
            info.supportPiece = piece
            if (entity is ServerPlayer) EntityDragger.pushFromOtherShips(entity, ship.id)
            info.serverRelativePlayerPosition = info.worldToSupport(ship).transformPosition(Vector3d(entity.x, entity.y, entity.z))
            info.serverRelativePlayerYaw = ShipDraggingMath.yawToShip(rotation, entity.yRot.toDouble())
        }
    }

    fun isValid(packet: PacketPlayerShipMotion): Boolean =
        packet.shipID != -1L && packet.x.isFinite() && packet.y.isFinite() && packet.z.isFinite() &&
            packet.yRot.isFinite() && packet.xRot.isFinite() &&
            packet.ticksSinceContact in 0 until EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES
}
