package org.valkyrienskies.mod.mixin.feature.poi;

import com.mojang.datafixers.util.Pair;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiManager.Occupancy;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.common.world.POIChunkSearcher;
import org.valkyrienskies.mod.mixinducks.world.OfLevel;

/**
 * @author Tomato
 * This atrocious mess of a mixin allows POIs in ship space to be detected.
 */
@Mixin(value = PoiManager.class, priority = 1100)
public abstract class MixinPOIManager implements OfLevel {

    @Unique
    private Level valkyrienskies$sLevel;

    @Shadow
    public abstract Stream<PoiRecord> getInChunk(Predicate<Holder<PoiType>> predicate, ChunkPos chunkPos, Occupancy occupancy);

    @Inject(method = "getInSquare", at = @At("HEAD"), cancellable = true)
    private void vs$getInSquare(final Predicate<Holder<PoiType>> predicate, final BlockPos pos, final int radius,
        final Occupancy occupancy, final CallbackInfoReturnable<Stream<PoiRecord>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, false);
        if (records != null) cir.setReturnValue(records);
    }

    @Inject(method = "getInRange", at = @At("HEAD"), cancellable = true)
    private void vs$getInRange(final Predicate<Holder<PoiType>> predicate, final BlockPos pos, final int radius,
        final Occupancy occupancy, final CallbackInfoReturnable<Stream<PoiRecord>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) cir.setReturnValue(records);
    }

    @Inject(method = "getCountInRange", at = @At("HEAD"), cancellable = true)
    private void vs$countInRange(final Predicate<Holder<PoiType>> predicate, final BlockPos pos, final int radius,
        final Occupancy occupancy, final CallbackInfoReturnable<Long> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) cir.setReturnValue(records.count());
    }

    @Inject(method = "findClosest(Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;",
        at = @At("HEAD"), cancellable = true)
    private void vs$findClosest(final Predicate<Holder<PoiType>> predicate, final BlockPos pos, final int radius,
        final Occupancy occupancy, final CallbackInfoReturnable<Optional<BlockPos>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) cir.setReturnValue(records.min(vs$byDistance(pos)).map(PoiRecord::getPos));
    }

    @Inject(method = "findClosest(Ljava/util/function/Predicate;Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;",
        at = @At("HEAD"), cancellable = true)
    private void vs$findClosestMatching(final Predicate<Holder<PoiType>> predicate, final Predicate<BlockPos> match,
        final BlockPos pos, final int radius, final Occupancy occupancy, final CallbackInfoReturnable<Optional<BlockPos>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) {
            cir.setReturnValue(records.filter(record -> match.test(record.getPos()))
                .min(vs$byDistance(pos)).map(PoiRecord::getPos));
        }
    }

    @Inject(method = "findClosestWithType", at = @At("HEAD"), cancellable = true)
    private void vs$findClosestWithType(final Predicate<Holder<PoiType>> predicate, final BlockPos pos, final int radius,
        final Occupancy occupancy, final CallbackInfoReturnable<Optional<Pair<Holder<PoiType>, BlockPos>>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) {
            cir.setReturnValue(records.min(vs$byDistance(pos)).map(record -> Pair.of(record.getPoiType(), record.getPos())));
        }
    }

    @Inject(method = "findAllClosestFirstWithType", at = @At("HEAD"), cancellable = true)
    private void vs$findAllClosestFirstWithType(final Predicate<Holder<PoiType>> predicate, final Predicate<BlockPos> match,
        final BlockPos pos, final int radius, final Occupancy occupancy,
        final CallbackInfoReturnable<Stream<Pair<Holder<PoiType>, BlockPos>>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) {
            cir.setReturnValue(records.filter(record -> match.test(record.getPos())).sorted(vs$byDistance(pos))
                .map(record -> Pair.of(record.getPoiType(), record.getPos())));
        }
    }

    @Inject(method = "getRandom", at = @At("HEAD"), cancellable = true)
    private void vs$getRandom(final Predicate<Holder<PoiType>> predicate, final Predicate<BlockPos> match,
        final Occupancy occupancy, final BlockPos pos, final int radius, final RandomSource random,
        final CallbackInfoReturnable<Optional<BlockPos>> cir) {
        final var records = vs$findNearbyPois(predicate, pos, radius, occupancy, true);
        if (records != null) {
            cir.setReturnValue(Util.toShuffledList(records, random).stream().map(PoiRecord::getPos).filter(match).findFirst());
        }
    }

    @Unique
    private Comparator<PoiRecord> vs$byDistance(final BlockPos pos) {
        final Vec3 center = VSGameUtilsKt.toWorldCoordinates(valkyrienskies$sLevel, pos);
        return Comparator.comparingDouble(record -> POIChunkSearcher.INSTANCE.getWorldPos(record, valkyrienskies$sLevel)
            .distanceToSqr(center));
    }

    @Unique
    @Nullable
    private Stream<PoiRecord> vs$findNearbyPois(final Predicate<Holder<PoiType>> predicate, final BlockPos pos, final int radius,
        final Occupancy occupancy, final boolean spherical) {
        if (!(valkyrienskies$sLevel instanceof final ServerLevel level)) {
            return null;
        }
        final var ships = VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips();
        if (ships.isEmpty()) return null;
        final Vec3 center = VSGameUtilsKt.toWorldCoordinates(level, pos);
        final double extent = radius + 1.0;
        final AABB bounds = new AABB(center, center).inflate(extent, spherical ? extent : Integer.MAX_VALUE, extent);
        final Set<ChunkPos> shipChunks = new LinkedHashSet<>();
        for (final LoadedServerShip ship : ships.getIntersecting(
            VectorConversionsMCKt.toJOML(bounds), VSGameUtilsKt.getDimensionId(level))) {
            ship.getActiveChunksSet().forEach((x, z) -> shipChunks.add(new ChunkPos(x, z)));
        }
        if (shipChunks.isEmpty() && VSGameUtilsKt.getShipManagingPos(level, pos) == null) {
            return null;
        }
        final var worldChunks = ChunkPos.rangeClosed(new ChunkPos(BlockPos.containing(center)), Math.floorDiv(radius, 16) + 1);
        final double radiusSquared = (double) radius * radius;
        return Stream.concat(worldChunks, shipChunks.stream()).flatMap(chunk -> getInChunk(predicate, chunk, occupancy)).filter(record -> {
            final Vec3 point = POIChunkSearcher.INSTANCE.getWorldPos(record, level);
            return spherical ? point.distanceToSqr(center) <= radiusSquared
                : Math.abs(point.x - center.x) <= radius && Math.abs(point.z - center.z) <= radius;
        });
    }

    @Override
    public Level getLevel() {
        return valkyrienskies$sLevel;
    }

    @Override
    public void setLevel(Level level) {
        valkyrienskies$sLevel = level;
    }
}
