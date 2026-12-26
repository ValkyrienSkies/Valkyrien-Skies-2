package org.valkyrienskies.mod.common.world;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

public final class ExplosionBlockLookup {
    private final Level level;
    private final List<Ship> ships = new ArrayList<>();
    private final Vector3d point = new Vector3d();

    public ExplosionBlockLookup(final Level level, final double x, final double y, final double z, final double radius) {
        this.level = level;
        if (level == null || radius <= 0.0) return;
        final AABBd bounds = new AABBd(x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, bounds)) {
            ships.add(ship);
        }
    }

    @Nullable
    public BlockPos shipBlock(final double x, final double y, final double z) {
        for (int i = 0; i < ships.size(); i++) {
            final Ship ship = ships.get(i);
            if (!ship.getWorldAABB().containsPoint(x, y, z)) continue;
            ship.getWorldToShip().transformPosition(point.set(x, y, z));
            final BlockPos pos = BlockPos.containing(point.x, point.y, point.z);
            if (!level.getBlockState(pos).isAir()) return pos;
        }
        return null;
    }
}
