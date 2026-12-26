package org.valkyrienskies.mod.common.networking

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import org.joml.Vector3d
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider
import org.valkyrienskies.mod.common.util.EntityDragger

object ClientShipMovement {
    private val pending = PendingEntityUpdates<PacketEntityShipMotion>()
    private var reconnect: PacketReconnectShip? = null
    private var reconnectPlayer: LocalPlayer? = null

    fun enqueue(minecraft: Minecraft, packet: PacketEntityShipMotion) {
        val connection = minecraft.connection
        minecraft.execute {
            if (connection != null && minecraft.connection === connection) receive(packet)
        }
    }

    fun correct(correction: PacketShipCorrection) {
        val player = Minecraft.getInstance().player ?: return
        val entity = if (correction.vehicleID == -1) player else player.rootVehicle.takeIf { it.id == correction.vehicleID } ?: return
        val ship = player.level().shipObjectWorld.allShips.getById(correction.shipID)
            ?: return entity.setPos(correction.worldX, correction.worldY, correction.worldZ)
        val local = Vector3d(correction.x, correction.y, correction.z)
        val piece = player.level().shipObjectWorld.allShips.getSplitPieces(ship.id)
            .minByOrNull { it.shipToWorld.transformPosition(local, Vector3d()).distanceSquared(correction.worldX, correction.worldY, correction.worldZ) }
        val position = (piece?.shipToWorld ?: ship.shipToWorld).transformPosition(local)
        entity.setPos(position.x, position.y, position.z)
        val info = (entity as IEntityDraggingInformationProvider).draggingInformation
        info.sweptBy = ship.id
        info.sweptPiece = piece
        info.ticksSinceSwept = 0
        info.sweptPosition = position
        info.sweptElasticity = EntityDragger.contactElasticity(entity, info.worldToSwept(ship), ship)
    }

    fun receive(packet: PacketEntityShipMotion) {
        val level = Minecraft.getInstance().level ?: return
        pending.useContext(level)
        pending.remove(packet.entityID)
        if (!apply(level, packet)) pending.put(packet.entityID, packet)
    }

    fun tick() {
        val level = Minecraft.getInstance().level
        pending.useContext(level)
        if (level != null) pending.tick { apply(level, it) }
        keepOnReconnectedShip()
    }

    fun clear() {
        pending.useContext(null)
        reconnect = null
        reconnectPlayer = null
    }

    fun reconnect(packet: PacketReconnectShip) {
        reconnect = packet
        reconnectPlayer = Minecraft.getInstance().player
    }

    fun isReconnecting() = reconnect != null

    // The client's copy of a moving ship lags behind the server's at first, which would leave the player behind
    private fun keepOnReconnectedShip() {
        val packet = reconnect ?: return
        val player = Minecraft.getInstance().player ?: return
        // A respawn or dimension change makes a new player, who did not reconnect on the ship
        val info = (player as IEntityDraggingInformationProvider).draggingInformation
        if (player !== reconnectPlayer || player.tickCount > 200 || (info.lastShipStoodOn == packet.shipID && player.onGround())) {
            if (player === reconnectPlayer && info.lastShipStoodOn == packet.shipID) info.shouldImpulseMovement = false
            reconnect = null
            reconnectPlayer = null
            return
        }
        val ship = player.level().shipObjectWorld.allShips.getById(packet.shipID) ?: return
        val local = Vector3d(packet.x, packet.y, packet.z)
        val piece = player.level().shipObjectWorld.allShips.getSplitPieces(ship.id)
            .minByOrNull { it.shipToWorld.transformPosition(local, Vector3d()).distanceSquared(player.x, player.y, player.z) }
        val position = (piece?.shipToWorld ?: ship.shipToWorld).transformPosition(local)
        player.setPos(position.x, position.y, position.z)
        player.setDeltaMovement(0.0, 0.0, 0.0)
    }

    internal fun apply(level: ClientLevel, packet: PacketEntityShipMotion): Boolean {
        val entity = level.getEntity(packet.entityID) ?: return false
        if (entity.isControlledByLocalInstance || entity is LocalPlayer) return true
        val ship = if (packet.shipID == -1L) null else
            level.shipObjectWorld.allShips.getById(packet.shipID) ?: return false
        val info = (entity as IEntityDraggingInformationProvider).draggingInformation
        info.applyNetworkShip(ship?.id, packet.ticksSinceContact)
        entity.syncPacketPositionCodec(packet.worldX, packet.worldY, packet.worldZ)
        entity.setOnGround(packet.onGround)
        val velocity = Vector3d(packet.xVel, packet.yVel, packet.zVel)
        if (ship == null) {
            info.addedMovementLastTick = Vector3d()
            info.addedYawRotLastTick = 0.0
            entity.lerpTo(packet.worldX, packet.worldY, packet.worldZ,
                packet.yRot.toFloat(), packet.xRot.toFloat(), 3, true)
            entity.lerpHeadTo(packet.headYaw.toFloat(), 3)
        } else {
            info.usesShipInterpolation = true
            info.lerpPositionOnShip = Vector3d(packet.x, packet.y, packet.z)
            info.lerpYawOnShip = packet.yRot
            info.lerpPitchOnShip = packet.xRot
            info.lerpHeadYawOnShip = packet.headYaw
            info.lerpSteps = 3
            info.headLerpSteps = 3
            ship.shipToWorld.transformDirection(velocity)
        }
        entity.setDeltaMovement(velocity.x, velocity.y, velocity.z)
        return true
    }
}
