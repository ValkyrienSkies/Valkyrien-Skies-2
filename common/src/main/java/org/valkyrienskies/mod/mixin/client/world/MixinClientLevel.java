package org.valkyrienskies.mod.mixin.client.world;

import static org.valkyrienskies.mod.common.ValkyrienSkiesMod.getVsCore;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientLevel.ClientLevelData;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3ic;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBic;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.util.AerodynamicUtils;
import org.valkyrienskies.core.internal.world.VsiClientShipWorld;
import org.valkyrienskies.core.util.AABBdUtilKt;
import org.valkyrienskies.core.util.VectorConversionsKt;
import org.valkyrienskies.mod.client.audio.SimpleSoundInstanceOnShip;
import org.valkyrienskies.mod.client.ShipParticleShelter;
import org.valkyrienskies.mod.common.IShipObjectWorldClientProvider;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ShipEffectLocations;
import org.valkyrienskies.mod.common.util.ClippedShipBox;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.config.DimensionParametersResolver;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.common.util.EntityLerper;
import org.valkyrienskies.mod.common.networking.ClientShipMovement;
import org.valkyrienskies.mod.util.McMathUtilKt;

@Mixin(ClientLevel.class)
public abstract class MixinClientLevel implements IShipObjectWorldClientProvider {
    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void vs$prepareShipInterpolation(Entity entity, CallbackInfo ci) {
        EntityLerper.INSTANCE.prepareTick(entity);
    }

    @Unique
    private static final int VS_ANIMATE_TICK_GLOBAL_SAMPLE_BUDGET = 1334;

    @Unique
    private final RandomSource vsRandom = RandomSource.create();

    @Shadow
    @Final
    private Minecraft minecraft;

    @NotNull
    @Override
    public VsiClientShipWorld getShipObjectWorld() {
        return ((IShipObjectWorldClientProvider) minecraft).getShipObjectWorld();
    }

    @Shadow
    private void trySpawnDripParticles(final BlockPos blockPos, final BlockState blockState,
        final ParticleOptions particleData, final boolean shapeDownSolid) {
    }

    @Shadow
    @Final
    private ClientChunkCache chunkSource;
    // Map from ChunkPos to the list of voxel chunks that chunk owns
    @Unique
    private final Map<ChunkPos, List<Vector3ic>> vs$knownChunks = new HashMap<>();

    // Maps chunk pos to number of ticks we have considered unloading the chunk
    @Unique
    private final Long2LongOpenHashMap vs$chunksToUnload = new Long2LongOpenHashMap();

    /**
     * The light that comes with a chunk is put in place section by section, and only this is called for it: onLightUpdate
     * is for what changes later. Without it a section read before its light arrived kept the wrong light.
     */
    @Inject(method = "setSectionDirtyWithNeighbors", at = @At("HEAD"))
    private void vs$readLightAgain(final int x, final int y, final int z, final CallbackInfo ci) {
        VsDynamicLight.invalidateLightSection(SectionPos.asLong(x, y, z));
    }

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void vs$invalidateShipGeometry(final BlockPos pos, final BlockState oldState,
        final BlockState newState, final int flags, final CallbackInfo ci) {
        if (oldState == newState) return;
        VsDynamicLight.invalidateLightingRevision();
        final Ship ship = VSGameUtilsKt.getShipManagingPos((ClientLevel) (Object) this, pos);
        if (ship != null) {
            VsDynamicLight.invalidateShipEmitters(ship.getId());
            if (oldState.blocksMotion() != newState.blocksMotion()) {
                ShipParticleShelter.invalidate(ship.getId());
            }
        }
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void postInit(ClientPacketListener clientPacketListener, ClientLevelData clientLevelData,
        ResourceKey resourceKey, Holder holder, int i, int j, Supplier supplier, LevelRenderer levelRenderer,
        boolean bl, long l, CallbackInfo ci) {
        if (getShipObjectWorld() != null) {
            DimensionParametersResolver.Parameters params = DimensionParametersResolver.INSTANCE.getDimensionMap().get(
                VSGameUtilsKt.getDimensionId((ClientLevel) (Object) this)
            );
            if (params != null) {
                getShipObjectWorld().addDimension(
                    VSGameUtilsKt.getDimensionId((ClientLevel) (Object) this),
                    VSGameUtilsKt.getYRange((ClientLevel) (Object) this),
                    params.getGravity(),
                    params.getSeaLevel(),
                    params.getMaxY()
                );
                return;
            }
            getShipObjectWorld().addDimension(
                VSGameUtilsKt.getDimensionId((ClientLevel) (Object) this),
                VSGameUtilsKt.getYRange((ClientLevel) (Object) this),
                McMathUtilKt.getDEFAULT_WORLD_GRAVITY(),
                AerodynamicUtils.DEFAULT_SEA_LEVEL,
                AerodynamicUtils.DEFAULT_MAX
            );
        }

    }


    @Inject(method = "disconnect", at = @At("TAIL"))
    private void afterDisconnect(final CallbackInfo ci) {
        ClientShipMovement.INSTANCE.clear();
        org.valkyrienskies.mod.client.network.VsNetworkClient.detach();
        getVsCore().getHooks().afterDisconnect();
    }

    // do particle ticks for ships near the player
    @Inject(
        at = @At("TAIL"),
        method = "animateTick"
    )
    private void afterAnimatedTick(final int posX, final int posY, final int posZ, final CallbackInfo ci) {
        boolean holdingBarrierItem = false;
        if (this.minecraft.gameMode.getPlayerMode() == GameType.CREATIVE) {
            for (final ItemStack itemStack : this.minecraft.player.getHandSlots()) {
                if (itemStack.getItem() == Blocks.BARRIER.asItem()) {
                    holdingBarrierItem = true;
                    break;
                }
            }
        }
        Player player = this.minecraft.player;
        assert player != null;

        final double playerScale = player.getBbWidth() / Player.STANDING_DIMENSIONS.width;


        // use more precise player position, since ship blocks aren't locked to the grid of integer coordinates in world space
        final Vec3 pos = player.position();

        final AABBdc playerCenterBB = new AABBd(pos.x, pos.y, pos.z, pos.x, pos.y, pos.z);
        final AABBd shipIntersectBB = AABBdUtilKt.expand(new AABBd(playerCenterBB), 32.0);
        final double biggerBBProbability = 668.0 / (32.0 * 32.0 * 32.0);
        final double smallerBBProbability = 668.0 / (16.0 * 16.0 * 16.0);

        final ClientLevel client = (ClientLevel) (Object) this;
        final List<Ship> nearbyShips = new ArrayList<>();
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(ClientLevel.class.cast(this), shipIntersectBB)) {
            if (ship.getShipAABB() == null) {
                continue;
            }
            final AABBdc shipWorldAABB = ship.getWorldAABB();
            if (shipWorldAABB != null && !shipWorldAABB.intersectsAABB(shipIntersectBB)
                && VSGameUtilsKt.getAllShips(client).getSplitPieces(ship.getId()).isEmpty()) {
                continue;
            }
            nearbyShips.add(ship);
        }
        if (nearbyShips.isEmpty()) {
            return;
        }

        final AABBd temp0 = new AABBd();
        final AABBi temp1 = new AABBi();
        final AABBd temp2 = new AABBd();
        final AABBi temp3 = new AABBi();
        final AABBi temp4 = new AABBi();
        final AABBi temp5 = new AABBi();
        final AABBd temp6 = new AABBd();
        final AABBd temp7 = new AABBd();

        int sampleBudget = VS_ANIMATE_TICK_GLOBAL_SAMPLE_BUDGET;
        final int shipCount = nearbyShips.size();
        final int startIndex = vsRandom.nextInt(shipCount);
        for (int shipIdx = 0; shipIdx < shipCount && sampleBudget > 0; shipIdx++) {
            final Ship ship = nearbyShips.get((startIndex + shipIdx) % shipCount);
            final AABBic shipVoxelAABB = ship.getShipAABB();
            if (shipVoxelAABB == null) {
                continue;
            }

            // Scaled to reduce lag for mini ships
            final AABBdc biggerBB = AABBdUtilKt.expand(temp6.set(playerCenterBB), 32.0 * playerScale);
            final AABBdc smallerBB = AABBdUtilKt.expand(temp7.set(playerCenterBB), 16.0 * playerScale);

            final var pieces = VSGameUtilsKt.getAllShips(client).getSplitPieces(ship.getId());
            for (int index = 0; index < Math.max(1, pieces.size()) && sampleBudget > 0; index++) {
                final var piece = pieces.isEmpty() ? null : pieces.get(index);
                if (piece != null && !piece.getWorldBounds().intersectsAABB(temp0.set(biggerBB))) continue;
                final var worldToShip = piece == null ? ship.getWorldToShip() : piece.getWorldToShip();
                // Only spawn particles in the intersection of the ship bounding box and the particle spawning bounding
                // boxes surrounding the player
                final AABBic biggerBBTransformed =
                    VectorConversionsKt.toAABBi(biggerBB.transform(worldToShip, temp0), temp1);
                final AABBic smallerBBTransformed =
                    VectorConversionsKt.toAABBi(smallerBB.transform(worldToShip, temp2), temp3);

                // Expand [shipVoxelAABB] by 1 on each side to account for blocks like torches not expanding the voxel AABB
                final AABBic biggerBBIntersection =
                    VectorConversionsKt.expand(shipVoxelAABB, 1, temp4).intersection(biggerBBTransformed);
                final AABBic smallerBBIntersection =
                    VectorConversionsKt.expand(shipVoxelAABB, 1, temp5).intersection(smallerBBTransformed);

                if (biggerBBIntersection.isValid()) {
                    sampleBudget -= animateTickVS(biggerBBIntersection, biggerBBProbability, holdingBarrierItem,
                        sampleBudget, piece);
                }
                if (sampleBudget > 0 && smallerBBIntersection.isValid()) {
                    sampleBudget -= animateTickVS(smallerBBIntersection, smallerBBProbability, holdingBarrierItem,
                        sampleBudget, piece);
                }
            }
        }
    }

    @Unique
    private int animateTickVS(
        final AABBic region,
        final double regionBlockProbability,
        final boolean holdingBarrierItem,
        final int maxBlocksToTick, final ShipPhysicalPiece piece
    ) {
        final int volume = (region.maxX() - region.minX() + 1) * (region.maxY() - region.minY() + 1)
            * (region.maxZ() - region.minZ() + 1);
        final double blocksToTickAsDouble = volume * regionBlockProbability;
        int blocksToTick = (int) Math.floor(blocksToTickAsDouble);
        // Handle the case of partial blocks to tick
        if (vsRandom.nextDouble() < blocksToTickAsDouble - blocksToTick) {
            blocksToTick++;
        }
        blocksToTick = Math.min(blocksToTick, maxBlocksToTick);
        if (blocksToTick <= 0) {
            return 0;
        }
        final ClientLevel thisAsClientLevel = ClientLevel.class.cast(this);
        final BlockPos.MutableBlockPos mutableBlockPos = new BlockPos.MutableBlockPos();

        final int minCX = SectionPos.blockToSectionCoord(region.minX());
        final int maxCX = SectionPos.blockToSectionCoord(region.maxX());
        final int minCZ = SectionPos.blockToSectionCoord(region.minZ());
        final int maxCZ = SectionPos.blockToSectionCoord(region.maxZ());

        // chunk lookup from level is very slow, this helps a lot
        final LevelChunk[][] chunkCache = new LevelChunk[maxCX - minCX + 1][maxCZ - minCZ + 1];

        for (int i = 0; i < blocksToTick; i++) {
            final int posX = region.minX() + vsRandom.nextInt(region.maxX() - region.minX() + 1);
            final int posY = region.minY() + vsRandom.nextInt(region.maxY() - region.minY() + 1);
            final int posZ = region.minZ() + vsRandom.nextInt(region.maxZ() - region.minZ() + 1);

            mutableBlockPos.set(posX, posY, posZ);
            if (thisAsClientLevel.isOutsideBuildHeight(mutableBlockPos)) continue;

            final int cx = SectionPos.blockToSectionCoord(posX) - minCX;
            final int cz = SectionPos.blockToSectionCoord(posZ) - minCZ;

            LevelChunk levelChunk = chunkCache[cx][cz];
            if (levelChunk == null) {
                levelChunk = thisAsClientLevel.getChunk(cx + minCX, cz + minCZ);
                chunkCache[cx][cz] = levelChunk;
            }

            if (piece != null && ClippedShipBox.Companion.classify(
                new AABBd(posX, posY, posZ, posX + 1, posY + 1, posZ + 1), piece)
                == ClippedShipBox.Location.REMOVED) continue;
            final BlockState blockState = levelChunk.getBlockState(mutableBlockPos);
            blockState.getBlock().animateTick(blockState, thisAsClientLevel, mutableBlockPos, vsRandom);
            final FluidState fluidState = levelChunk.getFluidState(mutableBlockPos);
            if (!fluidState.isEmpty()) {
                fluidState.animateTick(thisAsClientLevel, mutableBlockPos, vsRandom);
                final ParticleOptions particleOptions = fluidState.getDripParticle();
                if (particleOptions != null && vsRandom.nextInt(10) == 0) {
                    final boolean bl2 = blockState.isFaceSturdy(thisAsClientLevel, mutableBlockPos, Direction.DOWN);
                    final BlockPos blockPos = mutableBlockPos.below();
                    if (!thisAsClientLevel.isOutsideBuildHeight(blockPos)) {
                        this.trySpawnDripParticles(blockPos, levelChunk.getBlockState(blockPos), particleOptions, bl2);
                    }
                }
            }

            if (holdingBarrierItem && blockState.is(Blocks.BARRIER)) {
                thisAsClientLevel.addParticle(new BlockParticleOption(ParticleTypes.BLOCK_MARKER, blockState),
                    (double) posX + 0.5, (double) posY + 0.5,
                    (double) posZ + 0.5, 0.0, 0.0, 0.0);
            }
        }
        return blocksToTick;
    }

    @WrapOperation(
        method = "playSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZJ)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D"))
    private double vs$soundDelayDistance(Vec3 camera, double x, double y, double z,
        Operation<Double> original) {
        final var level = (ClientLevel) (Object) this;
        final var ships = VSGameUtilsKt.getAllShips(level);
        if (!ships.getSplitShipIds().isEmpty()) {
            final var ship = VSGameUtilsKt.getLoadedShipManagingPos(level, x, y, z);
            if (ship != null) {
                final var p = ShipEffectLocations.nearestBlock(ships.getSplitPieces(ship.getId()), x, y, z, camera);
                if (p != null) return camera.distanceToSqr(p.x, p.y, p.z);
            }
        }
        return original.call(camera, x, y, z);
    }

    @Redirect(
        at = @At(
            value = "NEW",
            target = "(Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFLnet/minecraft/util/RandomSource;DDD)Lnet/minecraft/client/resources/sounds/SimpleSoundInstance;"
        ),
        method = "playSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZJ)V"
    )
    private SimpleSoundInstance redirectNewSoundInstance(final SoundEvent soundEvent, final SoundSource soundSource,
        final float volume, final float pitch, final RandomSource randomSource, final double x, final double y,
        final double z) {

        final Ship ship = VSGameUtilsKt.getShipManagingPos(ClientLevel.class.cast(this), x, y, z);
        if (ship != null) {
            return new SimpleSoundInstanceOnShip(soundEvent, soundSource, volume, pitch, randomSource, x, y, z,
                ship);
        }

        return new SimpleSoundInstance(soundEvent, soundSource, volume, pitch, randomSource, x, y, z);
    }

}
