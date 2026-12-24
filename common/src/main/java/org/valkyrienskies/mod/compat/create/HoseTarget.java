package org.valkyrienskies.mod.compat.create;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

public final class HoseTarget {
    private HoseTarget() {
    }

    public static BlockPos resolve(final Level level, final BlockPos origin, final BlockPos target) {
        final Ship owner = VSGameUtilsKt.getShipManagingPos(level, origin);
        if (owner != null && (!level.getBlockState(target).canBeReplaced()
            || !level.getBlockState(target.below()).canBeReplaced())) {
            return target;
        }
        final AABB cell = new AABB(target);
        final AABB bounds = owner == null ? cell : VSGameUtilsKt.transformAabbToWorld(level, cell);
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, bounds)) {
            if (ship == owner) continue;
            final BlockPos other = BlockPos.containing(VectorConversionsMCKt.toMinecraft(
                VectorConversionsMCKt.toJOML(bounds).transform(ship.getWorldToShip())).getCenter());
            if (!level.isEmptyBlock(other) || !level.isEmptyBlock(other.below())) return other;
        }
        return owner == null ? target : BlockPos.containing(bounds.getCenter());
    }
}
