package org.valkyrienskies.mod.mixin.feature.spawn_player_on_ship;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.client.network.VsNetworkClient;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.networking.ClientShipMovement;
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer;
import org.valkyrienskies.mod.mixinducks.client.world.ClientChunkCacheDuck;

/**
 * Keeps the loading screen up until the ship chunk under the player is ready, as vanilla does for real chunks
 * Ready: the first ship packet has arrived, a reconnect onto a ship has settled, and the ship chunk under the
 * player's feet has rendered. Vanilla's 30 second limit still closes the screen.
 */
@Mixin(ReceivingLevelScreen.class)
public class MixinReceivingLevelScreen {

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;isChunkCompiled(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean vs$waitForShipUnderPlayer(final boolean compiled) {
        return compiled && vs$shipUnderPlayerReady();
    }

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;isOutsideBuildHeight(I)Z"))
    private boolean vs$waitForShipOutsideBuildHeight(final boolean outside) {
        return outside && vs$shipUnderPlayerReady();
    }

    @Unique
    private static boolean vs$shipUnderPlayerReady() {
        final Minecraft minecraft = Minecraft.getInstance();
        if (!VsNetworkClient.isActive()) return true;
        if (!VSGameUtilsKt.getShipObjectWorld(minecraft).isSyncedWithServer() || ClientShipMovement.INSTANCE.isReconnecting()) return false;
        final ClientLevel level = minecraft.level;
        final Vec3 below = minecraft.player.position().subtract(0, 0.5, 0);
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, new AABB(below, below))) {
            Matrix4dc toShip = ship.getWorldToShip();
            for (final ShipPhysicalPiece piece : VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId())) {
                if (piece.getWorldBounds().containsPoint(below.x, below.y, below.z)) toShip = piece.getWorldToShip();
            }
            final Vector3d inShip = toShip.transformPosition(below.x, below.y, below.z, new Vector3d());
            final BlockPos pos = BlockPos.containing(inShip.x, inShip.y, inShip.z);
            if (!ship.getActiveChunksSet().contains(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            if (level.getChunkSource() instanceof final ClientChunkCacheDuck cache) {
                final LevelChunk chunk = cache.vs$getShipChunks().get(ChunkPos.asLong(pos));
                if (chunk == null) return false;
                // An all-air section is never compiled
                if (level.isOutsideBuildHeight(pos) || chunk.getSection(chunk.getSectionIndex(pos.getY())).hasOnlyAir()) continue;
            }
            if (ShipBatchRenderer.usesMesh(level, (ClientShip) ship) && !ShipBatchRenderer.INSTANCE.isSectionCompiled(ship.getId(), pos)) return false;
        }
        return true;
    }
}
