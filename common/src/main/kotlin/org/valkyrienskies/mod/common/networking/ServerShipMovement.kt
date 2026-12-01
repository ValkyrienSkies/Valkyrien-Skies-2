package org.valkyrienskies.mod.common.networking

import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket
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
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.util.EntityDraggingInformation
import org.valkyrienskies.mod.common.util.ShipDraggingMath
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider
import org.valkyrienskies.mod.mixinducks.feature.tickets.PlayerKnownShipsDuck
import org.valkyrienskies.mod.mixinducks.server.ShipMovementListener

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
        val piece = if (packet.swept) null else pieces.minByOrNull { it.shipToWorld.transformPosition(local, Vector3d()).distanceSquared(entity.x, entity.y, entity.z) }
        val position = (piece?.shipToWorld ?: ship.shipToWorld).transformPosition(local, Vector3d())
        if (!position.isFinite) return
        // The client's copy of the ship may be off by the pose tolerance; keep that error out of the world
        val claimed = Vec3(position.x - entity.x, position.y - entity.y, position.z - entity.z)
        val allowed = Entity.collideBoundingBox(entity, claimed, entity.boundingBox, entity.level(),
            entity.level().getEntityCollisions(entity, entity.boundingBox.expandTowards(claimed)))
        val tolerance = VSCoreConfig.SERVER.network.shipPoseTolerance
        if (allowed.distanceToSqr(claimed) <= tolerance * tolerance) position.set(entity.x + allowed.x, entity.y + allowed.y, entity.z + allowed.z)
        val rotation = piece?.shipToWorld?.getUnnormalizedRotation(Quaterniond()) ?: ship.transform.shipToWorldRotation
        val yaw = (if (packet.swept) packet.yRot else ShipDraggingMath.yawToWorld(rotation, packet.yRot)).toFloat()
        val before = entity.position()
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
            // A point placed in a turned hull's frame leaves the box overlapping it
            if (packet.swept) EntityShipCollisionUtils.adjustShipDraggingMovement(entity, ship.id, Vector3d()).movement
                .let { entity.setPos(entity.x + it.x(), entity.y + it.y(), entity.z + it.z()) }
            // Rejected as vanilla rejects a move into blocks
            val into = EntityDragger.shipMovedInto(entity, before, ship.id)
            if (into != null) return correct(player, entity, into, before)
            if (packet.swept) {
                info.lastShipStoodOn = null
                info.sweptBy = ship.id
                info.sweptPosition = Vector3d(entity.x, entity.y, entity.z)
                info.ticksSinceSwept = packet.ticksSinceContact
            } else {
                info.applyNetworkShip(ship.id, packet.ticksSinceContact)
                info.supportPiece = piece
                info.serverRelativePlayerPosition = info.worldToSupport(ship).transformPosition(Vector3d(entity.x, entity.y, entity.z))
                info.serverRelativePlayerYaw = ShipDraggingMath.yawToShip(rotation, entity.yRot.toDouble())
            }
        }
    }

    fun correct(player: ServerPlayer, entity: Entity, shipID: Long, position: Vec3) {
        val ship = player.serverLevel().shipObjectWorld.allShips.getById(shipID)
        val known = ship != null && (player as PlayerKnownShipsDuck).vs_isKnownShip(shipID)
        if (entity === player) {
            // A client without the ship yet takes vanilla's correction
            if (!known) return player.connection.teleport(position.x, position.y, position.z, player.yRot, player.xRot)
            player.setPos(position)
            player.connection.resetPosition()
        } else {
            (player.connection as ShipMovementListener).`vs$onShipDrag`(entity, Vector3d(position.x - entity.x, position.y - entity.y, position.z - entity.z))
            entity.setPos(position)
            if (!known) return player.connection.send(ClientboundMoveVehiclePacket(entity))
        }
        val local = ship!!.worldToShip.transformPosition(Vector3d(position.x, position.y, position.z))
        VsMessages.SHIP_CORRECTION.sendToClient(player.playerWrapper,
            PacketShipCorrection(shipID, local.x, local.y, local.z, if (entity === player) -1 else entity.id, position.x, position.y, position.z))
    }

    fun isValid(packet: PacketPlayerShipMotion): Boolean =
        packet.shipID != -1L && packet.x.isFinite() && packet.y.isFinite() && packet.z.isFinite() &&
            packet.yRot.isFinite() && packet.xRot.isFinite() &&
            packet.ticksSinceContact in 0 until EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES
}
