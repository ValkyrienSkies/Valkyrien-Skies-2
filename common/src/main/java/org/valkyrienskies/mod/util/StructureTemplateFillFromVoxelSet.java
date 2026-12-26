package org.valkyrienskies.mod.util;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.ServerShip;

public interface StructureTemplateFillFromVoxelSet {
    default void vs$fillFromVoxelSet(@NotNull Level level, @NotNull Iterable<BlockPos> voxels,
        @Nullable ServerShip ship, @NotNull List<ServerShip> shipsBeingCopied, @NotNull Map<Long, Vector3d> centerPositions,
        @NotNull BlockPos min, @NotNull BlockPos max
    ) {
        vs$fillFromVoxelSet(level, voxels, ship, shipsBeingCopied, centerPositions, min, max, null);
    }

    void vs$fillFromVoxelSet(@NotNull Level level, @NotNull Iterable<BlockPos> voxels,
        @Nullable ServerShip ship, @NotNull List<ServerShip> shipsBeingCopied, @NotNull Map<Long, Vector3d> centerPositions,
        @NotNull BlockPos min, @NotNull BlockPos max, @Nullable Set<BlockPos> ownedVoxels
    );

    @NotNull List<Entity> vs$getCapturedEntities();

    @NotNull List<Entity> vs$takePlacedVehicles();
}
