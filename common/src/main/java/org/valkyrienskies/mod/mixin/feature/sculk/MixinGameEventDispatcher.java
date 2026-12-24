package org.valkyrienskies.mod.mixin.feature.sculk;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.SculkCatalystBlockEntity.CatalystListener;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventDispatcher;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.GameEventListenerRegistry;
import net.minecraft.world.phys.Vec3;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Mixin(GameEventDispatcher.class)
public abstract class MixinGameEventDispatcher {
    @Shadow
    ServerLevel level;

    @Shadow
    abstract void handleGameEventMessagesInQueue(List<GameEvent.ListenerInfo> list);

    @WrapMethod(method = "post")
    private void visitShipListeners(GameEvent gameEvent, Vec3 position, GameEvent.Context context, Operation<Void> original) {
        final Ship sourceShip = VSGameUtilsKt.getShipManagingPos(level, position);
        final Vec3 worldPos = sourceShip == null ? position : VSGameUtilsKt.toWorldCoordinates(sourceShip, position);
        original.call(gameEvent, worldPos, context);

        final int radius = gameEvent.getNotificationRadius();
        final AABBd bounds = new AABBd(
            worldPos.x - radius, worldPos.y - radius, worldPos.z - radius,
            worldPos.x + radius, worldPos.y + radius, worldPos.z + radius
        );
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, bounds)) {
            final AABBic hull = ship.getShipAABB();
            if (hull == null || !ship.getWorldAABB().intersectsSphere(worldPos.x, worldPos.y, worldPos.z, radius * radius)) continue;
            final AABBd localBounds = bounds.transform(ship.getWorldToShip(), new AABBd());
            localBounds.intersection(new AABBd(
                hull.minX(), hull.minY(), hull.minZ(), hull.maxX() + 1.0, hull.maxY() + 1.0, hull.maxZ() + 1.0
            ));
            if (!localBounds.isValid()) continue;
            final BlockPos min = BlockPos.containing(localBounds.minX, localBounds.minY, localBounds.minZ);
            final BlockPos max = BlockPos.containing(localBounds.maxX, localBounds.maxY, localBounds.maxZ);
            final boolean sameShip = sourceShip != null && sourceShip.getId() == ship.getId();
            final List<GameEvent.ListenerInfo> queue = new ArrayList<>();
            final GameEventListenerRegistry.ListenerVisitor visitor = (listener, listenerPos) -> {
                final boolean catalyst = gameEvent == GameEvent.ENTITY_DIE && listener instanceof CatalystListener;
                final Vec3 source;
                if (sameShip) {
                    source = position;
                } else if (catalyst) {
                    source = VectorConversionsMCKt.toMinecraft(
                        ship.getWorldToShip().transformPosition(VectorConversionsMCKt.toJOML(worldPos)));
                } else {
                    source = worldPos;
                }
                if (listener.getDeliveryMode() == GameEventListener.DeliveryMode.BY_DISTANCE) {
                    final Vec3 receiver = sameShip || catalyst ? listenerPos : VSGameUtilsKt.toWorldCoordinates(ship, listenerPos);
                    queue.add(new GameEvent.ListenerInfo(gameEvent, source, context, listener, receiver));
                } else {
                    listener.handleGameEvent(level, gameEvent, context, source);
                }
            };

            for (int x = SectionPos.blockToSectionCoord(min.getX()); x <= SectionPos.blockToSectionCoord(max.getX()); x++) {
                for (int z = SectionPos.blockToSectionCoord(min.getZ()); z <= SectionPos.blockToSectionCoord(max.getZ()); z++) {
                    final ChunkAccess chunk = level.getChunkSource().getChunkNow(x, z);
                    if (chunk == null) continue;
                    for (int y = SectionPos.blockToSectionCoord(min.getY()); y <= SectionPos.blockToSectionCoord(max.getY()); y++) {
                        chunk.getListenerRegistry(y).visitInRangeListeners(gameEvent, worldPos, context, visitor);
                    }
                }
            }
            if (!queue.isEmpty()) handleGameEventMessagesInQueue(queue);
        }
    }
}
