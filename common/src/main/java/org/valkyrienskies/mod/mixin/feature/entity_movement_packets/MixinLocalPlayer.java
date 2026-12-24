package org.valkyrienskies.mod.mixin.feature.entity_movement_packets;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Objects;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.entity.handling.VSEntityManager;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.networking.PacketPlayerShipMotion;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;
import org.valkyrienskies.mod.common.util.ShipDraggingMath;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

@Mixin(LocalPlayer.class)
public abstract class MixinLocalPlayer extends Entity {
    @Shadow private int positionReminder;
    @Unique private Long vs$lastSentShip;

    public MixinLocalPlayer(EntityType<?> entityType, Level level) {
        super(entityType, level);
    }

    @Inject(method = "sendPosition", at = @At("HEAD"))
    private void vs$sendFrameChangesImmediately(CallbackInfo ci) {
        final EntityDraggingInformation info = ((IEntityDraggingInformationProvider) this).getDraggingInformation();
        final Long shipId = info.sendsStanding() ? info.getLastShipStoodOn() : info.isSwept() ? info.getSweptBy() : null;
        if (!Objects.equals(shipId, vs$lastSentShip)) positionReminder = 20;
    }

    @WrapOperation(method = "sendPosition", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void wrapSendPosition(ClientPacketListener connection, Packet<?> packet, Operation<Void> original) {
        if (packet instanceof ServerboundMovePlayerPacket movement) {
            if (vs$sendShipMotion(this, -1, movement.isOnGround())) return;
            vs$lastSentShip = null;
        }
        original.call(connection, packet);
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void wrapSendVehiclePosition(ClientPacketListener connection, Packet<?> packet, Operation<Void> original) {
        final Entity vehicle = getRootVehicle();
        if (packet instanceof ServerboundMoveVehiclePacket && vehicle != this
            && vehicle.getControllingPassenger() == (Object) this) {
            if (VSEntityManager.INSTANCE.isShipyardSeat(vehicle)) return;
            if (vs$sendShipMotion(vehicle, vehicle.getId(), vehicle.onGround())) return;
        }
        original.call(connection, packet);
    }

    @Unique
    private boolean vs$sendShipMotion(Entity entity, int vehicleId, boolean onGround) {
        final IEntityDraggingInformationProvider provider = (IEntityDraggingInformationProvider) entity;
        final EntityDraggingInformation info = provider.getDraggingInformation();
        final boolean standing = info.sendsStanding();
        final Long shipId = standing ? info.getLastShipStoodOn() : info.isSwept() ? info.getSweptBy() : null;
        if (!provider.vs$shouldDrag() || shipId == null) return false;
        final Ship ship = VSGameUtilsKt.getShipObjectWorld(level()).getAllShips()
            .getById(shipId);
        if (ship == null) return false;
        if (standing && !VSGameUtilsKt.getAllShips(level()).getSplitPieces(ship.getId()).isEmpty()
            && (info.getSupportPiece() == null || !info.getSupportPiece().getWorldBounds().intersectsAABB(new AABBd(
                entity.getBoundingBox().minX, entity.getBoundingBox().minY - 0.01, entity.getBoundingBox().minZ,
                entity.getBoundingBox().maxX, entity.getBoundingBox().maxY, entity.getBoundingBox().maxZ)))
            && EntityShipCollisionUtils.recordSupportingShip(entity, ship.getId()) == null) return false;
        final Vector3d position = (standing ? info.worldToSupport(ship) : info.worldToSwept(ship))
            .transformPosition(new Vector3d(entity.getX(), entity.getY(), entity.getZ()));
        ValkyrienSkiesMod.getVsCore().getSimplePacketNetworking().sendToServer(new PacketPlayerShipMotion(
            ship.getId(), position.x, position.y, position.z,
            standing ? ShipDraggingMath.yawToShip(info.supportRotation(ship), entity.getYRot()) : entity.getYRot(), entity.getXRot(), onGround,
            standing ? info.getTicksSinceStoodOnShip() : info.getTicksSinceSwept(), vehicleId, !standing));
        if (vehicleId == -1) vs$lastSentShip = ship.getId();
        return true;
    }
}
