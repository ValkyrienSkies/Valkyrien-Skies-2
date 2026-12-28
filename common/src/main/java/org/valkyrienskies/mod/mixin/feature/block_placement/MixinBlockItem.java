package org.valkyrienskies.mod.mixin.feature.block_placement;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Intersectiond;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.PlayerUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.util.ClippedShipBox;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

@Mixin(BlockItem.class)
public abstract class MixinBlockItem {
    @Unique
    private static final double VS_OBSTRUCTION_SHRINK = 1.0E-3;

    @WrapOperation(
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/item/BlockItem;getPlacementState(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/level/block/state/BlockState;"
        ),
        method = "place"
    )
    private BlockState transformPlayerWhenPlacing(
        final BlockItem _instance, final BlockPlaceContext _ctx,
        final Operation<BlockState> original, final BlockPlaceContext ctx
    ) {
        if (ctx == null || ctx.getPlayer() == null) {
            return original.call(this, ctx);
        }
        return PlayerUtil.withPlacementPose(
            ctx.getPlayer(),
            ctx.getLevel(),
            ctx.getClickedPos(), ctx.getClickLocation(),
            () -> original.call(this, ctx)
        );
    }

    @WrapOperation(
        method = "canPlace",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;isUnobstructed(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Z"
        )
    )
    private boolean checkObstructions(
        final Level level, final BlockState blockState, final BlockPos blockPos, final CollisionContext ctx,
        Operation<Boolean> original, @Local(argsOnly = true) BlockPlaceContext blockPlaceContext
    ) {
        boolean result = original.call(level, blockState, blockPos, ctx);
        if (!result) {
            return false;
        }
        final VoxelShape voxelShape = blockState.getCollisionShape(level, blockPos, ctx);
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, blockPos);
        final Player player = blockPlaceContext.getPlayer();
        final List<ShipPhysicalPiece> pieces = ship == null ? List.of() : VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId());
        if (ship != null && vs$obstructsPlayer(ship, pieces, player, voxelShape, blockPos)) {
            return false;
        }
        final boolean checkBlockObstructions = VSGameConfig.SERVER.getBlockPlacement().getEnableBlockObstructionChecks();
        final boolean checkEntityObstructions = VSGameConfig.SERVER.getBlockPlacement().getEnableEntityObstructionChecks();
        if (!checkBlockObstructions && !checkEntityObstructions) {
            return true;
        }

        if (voxelShape.isEmpty()) {
            return true;
        }

        final List<AABBd> placementBoxes = vs$getCollisionBoxes(voxelShape, blockPos);
        if (placementBoxes.isEmpty()) {
            return true;
        }

        if (ship != null) {
            final Matrix4dc shipToWorld = ship.getShipToWorld();
            if (checkBlockObstructions && (pieces.isEmpty() ? vs$hasObstructionWithWorldBlocks(level, placementBoxes, shipToWorld)
                : vs$hasPieceObstructionWithWorldBlocks(level, placementBoxes, pieces))) {
                return false;
            }
            if (checkEntityObstructions && vs$hasObstructionWithEntities(level, placementBoxes, shipToWorld,
                pieces, voxelShape, blockPos, player)) {
                return false;
            }
            return true;
        }

        final AABBd worldBounds = VectorConversionsMCKt.toJOML(voxelShape.bounds().move(blockPos));
        if (checkBlockObstructions && vs$hasWorldPlacementObstructionWithShips(level, placementBoxes, worldBounds)) {
            return false;
        }

        return true;
    }

    @Unique
    private static boolean vs$obstructsPlayer(final Ship ship, final List<ShipPhysicalPiece> pieces, final Player player,
        final VoxelShape voxelShape, final BlockPos blockPos) {
        if (player == null || player.isRemoved() || !player.blocksBuilding || voxelShape.isEmpty()
            || player.level().getEntity(player.getId()) != player) {
            return false;
        }
        final var bounds = VectorConversionsMCKt.toJOML(player.getBoundingBox().deflate(0.1));
        if (!pieces.isEmpty()) {
            return ClippedShipBox.Companion.intersectsPlacement(pieces, voxelShape, blockPos, bounds);
        }
        for (final AABB box : voxelShape.toAabbs()) {
            if (vs$testObAab(VectorConversionsMCKt.toJOML(box.move(blockPos)), ship.getShipToWorld(), bounds)) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean vs$hasObstructionWithWorldBlocks(
        final Level level, final List<AABBd> placementBoxes, final Matrix4dc shipToWorld
    ) {
        for (final AABBd placementBox : placementBoxes) {
            if (vs$hasObstructionWithBlockCollisionShapes(level, placementBox, shipToWorld)) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean vs$hasObstructionWithEntities(
        final Level level, final List<AABBd> placementBoxes, final Matrix4dc shipToWorld,
        final List<ShipPhysicalPiece> pieces, final VoxelShape voxelShape, final BlockPos blockPos, final Player player
    ) {
        final AABBd worldBounds = placementBoxes.get(0).transform(shipToWorld, new AABBd());
        for (int i = 1; i < placementBoxes.size(); i++) {
            worldBounds.union(placementBoxes.get(i).transform(shipToWorld, new AABBd()));
        }
        for (final ShipPhysicalPiece piece : pieces) {
            for (final AABBd placementBox : placementBoxes) {
                worldBounds.union(placementBox.transform(piece.getShipToWorld(), new AABBd()));
            }
        }

        for (final Entity entity : level.getEntities((Entity) null, VectorConversionsMCKt.toMinecraft(worldBounds))) {
            if (entity == player || entity.isRemoved() || !entity.blocksBuilding) {
                continue;
            }
            final AABBd entityAABB = VectorConversionsMCKt.toJOML(entity.getBoundingBox().deflate(1.0E-7));
            if (!pieces.isEmpty()) {
                if (ClippedShipBox.Companion.intersectsPlacement(pieces, voxelShape, blockPos, entityAABB)) {
                    return true;
                }
                continue;
            }
            for (final AABBd placementBox : placementBoxes) {
                if (vs$testObAab(placementBox, shipToWorld, entityAABB)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Unique
    private static boolean vs$hasWorldPlacementObstructionWithShips(
        final Level level, final List<AABBd> placementBoxes, final AABBd worldBounds
    ) {
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, worldBounds)) {
            final Matrix4dc worldToShip = ship.getWorldToShip();
            final List<ShipPhysicalPiece> pieces = VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId());
            for (final AABBd placementBox : placementBoxes) {
                if (pieces.isEmpty() ? vs$hasObstructionWithBlockCollisionShapes(level, placementBox, worldToShip)
                    : vs$hasPieceObstructionWithShipBlocks(level, placementBox, pieces)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Unique
    private static boolean vs$hasObstructionWithBlockCollisionShapes(
        final Level level, final AABBd placementBox, final Matrix4dc placementToBlockSpace
    ) {
        final AABBd shrunkenPlacementBox = vs$deflateAabb(placementBox, VS_OBSTRUCTION_SHRINK);
        if (shrunkenPlacementBox == null) {
            return false;
        }
        return vs$anyBlockBox(level, shrunkenPlacementBox.transform(placementToBlockSpace, new AABBd()),
            blockBox -> vs$testObAab(shrunkenPlacementBox, placementToBlockSpace, blockBox));
    }

    @Unique
    private static boolean vs$hasPieceObstructionWithWorldBlocks(
        final Level level, final List<AABBd> placementBoxes, final List<ShipPhysicalPiece> pieces
    ) {
        for (final AABBd placementBox : placementBoxes) {
            final AABBd shrunkenPlacementBox = vs$deflateAabb(placementBox, VS_OBSTRUCTION_SHRINK);
            if (shrunkenPlacementBox == null) {
                continue;
            }
            for (final ShipPhysicalPiece piece : pieces) {
                final ClippedShipBox clipped = ClippedShipBox.Companion.clip(shrunkenPlacementBox, piece);
                if (clipped == null) {
                    continue;
                }
                final AABBd bounds = new AABBd(clipped.getVertices().get(0), clipped.getVertices().get(0));
                for (final Vector3d vertex : clipped.getVertices()) {
                    bounds.union(vertex);
                }
                if (vs$anyBlockBox(level, bounds, clipped::intersects)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Unique
    private static boolean vs$hasPieceObstructionWithShipBlocks(
        final Level level, final AABBd placementBox, final List<ShipPhysicalPiece> pieces
    ) {
        final AABBd shrunkenPlacementBox = vs$deflateAabb(placementBox, VS_OBSTRUCTION_SHRINK);
        if (shrunkenPlacementBox == null) {
            return false;
        }
        for (final ShipPhysicalPiece piece : pieces) {
            if (vs$anyBlockBox(level, shrunkenPlacementBox.transform(piece.getWorldToShip(), new AABBd()), blockBox -> {
                final ClippedShipBox clipped = ClippedShipBox.Companion.clip(blockBox, piece);
                return clipped != null && clipped.intersects(shrunkenPlacementBox);
            })) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean vs$anyBlockBox(final Level level, final AABBd region, final Predicate<AABBd> test) {
        final MutableBlockPos mutablePos = new MutableBlockPos();
        final int minX = Mth.floor(region.minX()), minY = Mth.floor(region.minY()), minZ = Mth.floor(region.minZ());
        final int maxX = Mth.floor(region.maxX()), maxY = Mth.floor(region.maxY()), maxZ = Mth.floor(region.maxZ());
        for (int x = minX - 1; x <= maxX + 1; x++) {
            for (int y = minY - 1; y <= maxY + 1; y++) {
                for (int z = minZ - 1; z <= maxZ + 1; z++) {
                    mutablePos.set(x, y, z);
                    final BlockState blockState = level.getBlockState(mutablePos);
                    final boolean around = x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ;
                    if (around && !blockState.hasLargeCollisionShape()) {
                        continue;
                    }
                    final VoxelShape blockShape = blockState.getCollisionShape(level, mutablePos);
                    for (final AABB blockBox : blockShape.toAabbs()) {
                        if (test.test(VectorConversionsMCKt.toJOML(blockBox.move(x, y, z)))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    // TODO: Move to ValkyrienSkies.kt as an AABBd helper
    @Unique
    private static AABBd vs$deflateAabb(final AABBd source, final double amount) {
        final double minX = source.minX() + amount;
        final double minY = source.minY() + amount;
        final double minZ = source.minZ() + amount;
        final double maxX = source.maxX() - amount;
        final double maxY = source.maxY() - amount;
        final double maxZ = source.maxZ() - amount;

        if (minX >= maxX || minY >= maxY || minZ >= maxZ) {
            return null;
        }

        return new AABBd(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Unique
    private static List<AABBd> vs$getCollisionBoxes(final VoxelShape voxelShape, final BlockPos blockPos) {
        final List<AABBd> boxes = new ArrayList<>();
        for (final AABB box : voxelShape.toAabbs()) {
            boxes.add(VectorConversionsMCKt.toJOML(box.move(blockPos)));
        }
        return boxes;
    }

    @Unique
    private static boolean vs$testObAab(AABBd aabb, Matrix4dc transform, AABBd other) {
        // Unit axes of the OBB; the transform's scale goes into its half-extents
        Vector3d tX = new Vector3d(transform.m00(), transform.m01(), transform.m02());
        Vector3d tY = new Vector3d(transform.m10(), transform.m11(), transform.m12());
        Vector3d tZ = new Vector3d(transform.m20(), transform.m21(), transform.m22());
        final Vector3d halfSize = aabb.getSize(new Vector3d()).mul(0.5).mul(tX.length(), tY.length(), tZ.length());
        tX.normalize();
        tY.normalize();
        tZ.normalize();
        Vector3d transformedCenter = transform.transformPosition(aabb.center(new Vector3d()));
        // Axes of an AABB are world axes by definition.
        final Vector3d wX = new Vector3d(1, 0, 0);
        final Vector3d wY = new Vector3d(0, 1, 0);
        final Vector3d wZ = new Vector3d(0, 0, 1);

        return Intersectiond.testObOb(
            transformedCenter,
            tX, tY, tZ, halfSize,
            other.center(new Vector3d()),
            wX, wY, wZ, other.getSize(new Vector3d()).mul(0.5)
        );
    }

}
