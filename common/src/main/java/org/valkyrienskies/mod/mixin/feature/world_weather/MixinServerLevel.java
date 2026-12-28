package org.valkyrienskies.mod.mixin.feature.world_weather;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.biome.Biome.Precipitation;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

@Mixin(ServerLevel.class)
public abstract class MixinServerLevel {

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;findLightningTargetAround(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
    private BlockPos vs2$lightningTargetIncludingShips(
        ServerLevel level, BlockPos pos, Operation<BlockPos> original,
        LevelChunk chunk
    ) {
        if (VSGameUtilsKt.getShipManagingPos(level, chunk.getPos()) == null) {
            return original.call(level, pos);
        }
        return CompatUtil.INSTANCE.getWorldHeightmapPosIncludingShips(level, Heightmap.Types.MOTION_BLOCKING, pos);
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LightningBolt;moveTo(Lnet/minecraft/world/phys/Vec3;)V"))
    private void vs2$attachLightningBoltToShip(
        LightningBolt bolt, Vec3 pos, Operation<Void> original,
        LevelChunk chunk
    ) {
        original.call(bolt, pos);
        Ship ship = VSGameUtilsKt.getShipManagingPos(bolt.level(), chunk.getPos());
        if (ship != null) {
            ((IEntityDraggingInformationProvider) (Object) bolt).vs$dragImmediately(ship);
        }
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getHeightmapPos(Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
    private BlockPos occlude(
        ServerLevel level, Types types, BlockPos pos, Operation<BlockPos> original,
        LevelChunk chunk
    ) {
        BlockPos result = original.call(level, types, pos);

        // Simple comparison with no ray casting. Ships will not occlude each other or world.
        Ship ship = VSGameUtilsKt.getShipManagingPos(level, chunk.getPos());
        if (ship != null) {
            BlockPos worldPos = BlockPos.containing(CompatUtil.INSTANCE.toSameSpaceAs(level, result.getCenter(), (Ship)null, ship));
            BlockPos worldHeight = original.call(level, types, worldPos);
            if (worldHeight.getY() > worldPos.getY()) { // the ship block is occluded by a world block above it
                // Return an invalid BlockPos for which no snowfall and freezing will ever occur.
                return BlockPos.ZERO.above(level.getMinBuildHeight() - 1);
            }
        }
        return result;
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"))
    private Holder<Biome> useBiomeAtWorldPos(ServerLevel level, BlockPos pos, Operation<Holder<Biome>> original,
        LevelChunk chunk) {
        if (pos.getY() < level.getMinBuildHeight()) {
            // Occluded, see above. The biome has no effect below the world, and the ship transform would lead to one far away.
            return original.call(level, chunk.getPos().getMiddleBlockPosition(pos.getY()));
        }
        return original.call(level, vs$weatherPosition(level, chunk, pos));
    }

    @WrapOperation(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
    private Precipitation usePrecipitationAtWorldPos(Biome instance, BlockPos pos, Operation<Precipitation> original,
        LevelChunk chunk) {
        ServerLevel level = ServerLevel.class.cast(this);
        return original.call(instance, vs$weatherPosition(level, chunk, pos));
    }

    @Unique
    private static BlockPos vs$weatherPosition(final ServerLevel level, final LevelChunk chunk, final BlockPos pos) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, chunk.getPos());
        return ship == null ? pos : BlockPos.containing(CompatUtil.INSTANCE.toSameSpaceAs(level, pos.getCenter(), (Ship) null, ship));
    }
}
