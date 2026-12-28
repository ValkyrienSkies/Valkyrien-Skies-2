package org.valkyrienskies.mod.compat.create;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.fluid.ShipFluidStateQueries;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

public final class HoseTarget {
    private HoseTarget() {
    }

    public static BlockPos resolve(final Level level, final BlockPos origin, final BlockPos target) {
        return resolve(level, origin, target, false, null);
    }

    public static BlockPos fillRoot(final Level level, final BlockPos origin, final BlockPos target,
        final @Nullable BooleanProperty fillable) {
        return resolve(level, origin, target, true, fillable);
    }

    private static BlockPos resolve(final Level level, final BlockPos origin, final BlockPos target,
        final boolean filling, final @Nullable BooleanProperty fillable) {
        final Ship owner = VSGameUtilsKt.getShipManagingPos(level, origin);
        if (owner != null && ((!origin.equals(target) && !level.getBlockState(target).canBeReplaced())
            || !level.getBlockState(target.below()).canBeReplaced()
            || (filling && containsRoot(level, owner, target, fillable)))) return target;

        final Vec3 center = VSGameUtilsKt.toWorldCoordinates(level, Vec3.atCenterOf(target));
        final Vec3 below = VSGameUtilsKt.toWorldCoordinates(level, Vec3.atCenterOf(target.below()));
        final AABB bounds = new AABB(center, below).inflate(0.5);
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, bounds)) {
            if (ship == owner) continue;
            final BlockPos other = local(ship, center);
            if (!level.isEmptyBlock(other) || !level.isEmptyBlock(other.below())
                || (filling && containsRoot(level, ship, other, fillable))) return other;
            if (fillable != null) {
                final BlockPos support = local(ship, below);
                if (level.getBlockState(support).hasProperty(fillable)) return support.above();
            }
        }
        if (owner == null) return target;
        if (fillable != null && level.getBlockState(BlockPos.containing(below)).hasProperty(fillable)) {
            return BlockPos.containing(below).above();
        }
        return BlockPos.containing(center);
    }

    private static BlockPos local(final Ship ship, final Vec3 point) {
        return BlockPos.containing(VectorConversionsMCKt.toMinecraft(
            ship.getWorldToShip().transformPosition(VectorConversionsMCKt.toJOML(point))));
    }

    private static boolean containsRoot(final Level level, final Ship ship, final BlockPos target,
        final @Nullable BooleanProperty fillable) {
        if (fillable != null) {
            for (final Direction direction : Direction.Plane.HORIZONTAL) {
                if (level.getBlockState(target.relative(direction)).hasProperty(fillable)) return true;
            }
            return false;
        }
        if (ShipFluidStateQueries.local(level, ship, target) != null) return true;
        final var bounds = ship.getShipAABB();
        if (bounds == null || target.getX() <= bounds.minX() || target.getX() >= bounds.maxX()
            || target.getY() <= bounds.minY() || target.getY() > bounds.maxY()
            || target.getZ() <= bounds.minZ() || target.getZ() >= bounds.maxZ()) return false;
        final BlockPos.MutableBlockPos pos = target.mutable();
        for (final Direction direction : Direction.values()) {
            if (direction == Direction.UP) continue;
            pos.set(target);
            do {
                pos.move(direction);
                if (pos.getX() < bounds.minX() || pos.getX() > bounds.maxX() || pos.getY() < bounds.minY()
                    || pos.getZ() < bounds.minZ() || pos.getZ() > bounds.maxZ() || !level.hasChunkAt(pos)) return false;
            } while (!level.getBlockState(pos).isFaceSturdy(level, pos, direction.getOpposite()));
        }
        return true;
    }
}
