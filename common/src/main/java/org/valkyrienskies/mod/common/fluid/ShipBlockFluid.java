package org.valkyrienskies.mod.common.fluid;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;

final class ShipBlockFluid {
    private ShipBlockFluid() { }

    static VoxelShape shape(final Level level, final BlockPos pos, final FluidState fluid) {
        final double height = fluid.getHeight(level, pos);
        if (!(height > 0)) return Shapes.empty();
        final VoxelShape liquid = Shapes.box(0, 0, 0, 1, Math.min(1, height), 1);
        final VoxelShape solid = level.getBlockState(pos).getCollisionShape(level, pos);
        return solid.isEmpty() ? liquid : Shapes.joinUnoptimized(liquid, solid, BooleanOp.ONLY_FIRST);
    }

    static FluidState at(final Level level, final Vector3d point) {
        final BlockPos pos = BlockPos.containing(point.x, point.y, point.z);
        if (!level.hasChunkAt(pos)) return Fluids.EMPTY.defaultFluidState();
        final FluidState fluid = level.getFluidState(pos);
        if (fluid.isEmpty()) return fluid;
        for (final var part : shape(level, pos, fluid).toAabbs()) {
            if (part.contains(point.x - pos.getX(), point.y - pos.getY(), point.z - pos.getZ())) return fluid;
        }
        return Fluids.EMPTY.defaultFluidState();
    }
}
