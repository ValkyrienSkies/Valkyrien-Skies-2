package org.valkyrienskies.mod.forge.compat.parcool;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.common.util.ShipCollisionQuery;

public final class ShipGrip {
    private ShipGrip() {}

    public static BlockPos findBlock(final Level level, final Vec3 point, final BlockPos pos) {
        if (level.isLoaded(pos) && level.getBlockState(pos).isAir()) {
            for (final Vector3d local : VSGameUtilsKt.transformToNearbyShipsAndWorld(level, point.x, point.y, point.z, 0.1)) {
                final BlockPos block = BlockPos.containing(local.x, local.y, local.z);
                if (level.isLoaded(block) && !level.getBlockState(block).isAir()) return block;
            }
        }
        return pos;
    }

    public static void follow(final Player player) {
        if (player == null || player.isPassenger()) return;
        final AABB body = player.getBoundingBox();
        final AABB hands = new AABB(body.minX - 0.2, body.maxY - 0.55, body.minZ - 0.2,
            body.maxX + 0.2, body.maxY + 0.55, body.maxZ + 0.2);
        final Level level = player.level();
        if (level.getBlockCollisions(player, hands).iterator().hasNext()) return;
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, hands)) {
            final ShipCollisionQuery query = EntityShipCollisionUtils.INSTANCE.createShipCollisionQuery(
                player, hands, level, ship.getId());
            if (query.isEmpty()) continue;
            if (query.penetrationResponse(hands.minX, hands.minY, hands.minZ,
                hands.maxX, hands.maxY, hands.maxZ).lengthSquared() > 0.0) {
                ((IEntityDraggingInformationProvider) player).vs$dragImmediately(ship);
                return;
            }
        }
    }

    public static Rotation barRotation(final Ship ship) {
        final Vector3d east = ship.getShipToWorld().transformDirection(new Vector3d(1, 0, 0));
        if (Math.abs(east.x) >= Math.abs(east.z)) return east.x < 0 ? Rotation.CLOCKWISE_180 : Rotation.NONE;
        return east.z > 0 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90;
    }
}
