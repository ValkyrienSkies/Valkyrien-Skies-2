package org.valkyrienskies.mod.mixin.client.multiplayer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.network.VsNetworkClient;
import org.valkyrienskies.mod.common.IShipObjectWorldClientCreator;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.entity.handling.WorldEntityHandler;

@Mixin(ClientPacketListener.class)
public class MixinClientPacketListener {

    @Shadow
    private ClientLevel level;

    @Inject(method = "handleLogin", at = @At("HEAD"))
    private void vs$beginPlay(final ClientboundLoginPacket packet, final CallbackInfo ci) {
        VsNetworkClient.beginPlay();
    }

    @Inject(
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/util/thread/BlockableEventLoop;)V",
            shift = Shift.AFTER
        ),
        method = "handleLogin"
    )
    private void beforeHandleLogin(final ClientboundLoginPacket packet, final CallbackInfo ci) {
        ((IShipObjectWorldClientCreator) Minecraft.getInstance()).createShipObjectWorldClient();
        VsNetworkClient.attach(Minecraft.getInstance(), ((ClientPacketListener) (Object) this).getConnection());
    }

    /**
     * Spawn [ShipMountingEntity] on client side
     */
    @Inject(method = "handleAddEntity",
        at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/util/thread/BlockableEventLoop;)V"),
        cancellable = true)
    private void handleShipMountingEntity(final ClientboundAddEntityPacket packet, final CallbackInfo ci) {
        if (packet.getType().equals(ValkyrienSkiesMod.SHIP_MOUNTING_ENTITY_TYPE)) {
            ci.cancel();
            final double d = packet.getX();
            final double e = packet.getY();
            final double f = packet.getZ();
            final Entity entity = ValkyrienSkiesMod.SHIP_MOUNTING_ENTITY_TYPE.create(level);
            final int i = packet.getId();
            entity.syncPacketPositionCodec(d, e, f);
            entity.moveTo(d, e, f);
            entity.setXRot((float) (packet.getXRot() * 360) / 256.0f);
            entity.setYRot((float) (packet.getYRot() * 360) / 256.0f);
            entity.setId(i);
            entity.setUUID(packet.getUUID());
            this.level.putNonPlayerEntity(i, entity);
        }
    }

    /**
     * If the player picks up an item/arrow that is on shipyard, animation picking it up has problem lerping the position.
     * To prevent this, the entity is repositioned from shipyard to world again.
     * @author Bunting_chj
     */

    @WrapOperation(
        method = "handleTakeItemEntity",
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getEntity(I)Lnet/minecraft/world/entity/Entity;")
    )
    private Entity setPositionBackToWorld(ClientLevel level, int i, Operation<Entity> getEntity) {
        Entity entity = getEntity.call(level, i);
        if(VSGameUtilsKt.getShipManaging(entity) instanceof ClientShip ship) {
            WorldEntityHandler.INSTANCE.moveEntityFromShipyardToWorld(entity, ship);
        }
        return entity;
    }

    /**
     * When mc receives a tp packet it lerps it between 2 positions in 3 steps, this is bad for ships it gets stuck in a
     * unloaded chunk clientside and stays there until rejoining the server.
     */
    @WrapOperation(method = "handleTeleportEntity", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;lerpTo(DDDFFIZ)V"))
    private void teleportingWithNoStep(final Entity instance,
        final double x, final double y, final double z,
        final float yRot, final float xRot,
        final int lerpSteps, final boolean teleport, final Operation<Void> lerpTo) {
        if (VSGameUtilsKt.getLoadedShipManagingPos(instance.level(), instance.getX(), instance.getY(), instance.getZ()) !=
            null) {
            instance.setPos(x, y, z);
            lerpTo.call(instance, x, y, z, yRot, xRot, 1, teleport);
        } else {
            lerpTo.call(instance, x, y, z, yRot, xRot, lerpSteps, teleport);
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("RETURN"))
    private void reseatAfterTeleport(final ClientboundPlayerPositionPacket packet, final CallbackInfo ci) {
        VSGameUtilsKt.reseatAfterTeleport(Minecraft.getInstance().player);
    }
}
