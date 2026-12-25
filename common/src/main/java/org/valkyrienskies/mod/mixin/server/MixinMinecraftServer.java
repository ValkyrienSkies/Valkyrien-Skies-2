package org.valkyrienskies.mod.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.valkyrienskies.core.internal.physics.VsiFluidGameplaySnapshot;
import org.valkyrienskies.mod.common.fluid.FractionalFluidLifecycle;
import org.valkyrienskies.mod.common.fluid.FractionalFluidTransferScope;
import org.valkyrienskies.mod.common.fluid.RetainedFluidBlockInteractions;
import org.valkyrienskies.mod.common.fluid.ShipFluidInteraction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import kotlin.Unit;
import net.minecraft.BlockUtil;
import net.minecraft.BlockUtil.FoundRectangle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraft.world.level.portal.PortalShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;
import org.valkyrienskies.core.internal.VsiGameServer;
import org.valkyrienskies.core.internal.VsiTerrainTransfer;
import org.valkyrienskies.core.internal.VsiTerrainTransferException;
import org.valkyrienskies.core.api.ships.ShipTeleportData;
import org.valkyrienskies.core.internal.physics.VsiFluidOutflow;
import org.valkyrienskies.core.internal.physics.VsiFluidOutflowResult;
import org.valkyrienskies.core.internal.physics.VsiFluidSourceWithdrawal;
import org.valkyrienskies.core.internal.physics.VsiFluidSourceObservation;
import org.valkyrienskies.core.internal.physics.VsiFluidSourceWithdrawalResult;
import org.valkyrienskies.core.internal.ships.VsiLoadedServerShip;
import org.valkyrienskies.core.internal.world.VsiPlayer;
import org.valkyrienskies.core.internal.world.VsiServerShipWorld;
import org.valkyrienskies.core.internal.world.VsiPipeline;
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider;
import org.valkyrienskies.mod.common.ShipSavedData;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.config.DimensionParametersResolver;
import org.valkyrienskies.mod.common.config.MassDatapackResolver;
import org.valkyrienskies.mod.common.assembly.ShipModelOffset;
import org.valkyrienskies.mod.common.distant.DistantShipServer;
import org.valkyrienskies.mod.common.fluid.VanillaFluidFlowWindProvider;
import org.valkyrienskies.mod.common.fluid.FluidSourceWithdrawalHandler;
import org.valkyrienskies.mod.common.fluid.FractionalFluidSources;
import org.valkyrienskies.mod.common.fluid.WorldFluidOutflowManager;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.portals.ShipPortalRegistry;
import org.valkyrienskies.mod.common.util.EntityDragger;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;
import org.valkyrienskies.mod.common.util.ShipChunkTransfer;
import org.valkyrienskies.mod.common.util.ShipSettingsKt;
import org.valkyrienskies.mod.common.util.VSLevelChunk;
import org.valkyrienskies.mod.common.util.VSServerLevel;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.common.world.ChunkManagement;
import org.valkyrienskies.mod.common.world.ServerPhysicsPause;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.Weather2Compat;
import org.valkyrienskies.mod.compat.immersiveportals.ImmersiveShipPortals;
import org.valkyrienskies.mod.util.KrunchSupport;
import org.valkyrienskies.mod.util.McMathUtilKt;

@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer implements IShipObjectWorldServerProvider, VsiGameServer {
    @Shadow
    private PlayerList playerList;

    @Shadow
    public abstract ServerLevel overworld();

    @Shadow
    public abstract Iterable<ServerLevel> getAllLevels();

    @Unique
    private VsiServerShipWorld shipWorld;

    @Unique
    private VsiPipeline vsPipeline;

    @Unique
    private final ServerPhysicsPause vs$physicsPause = new ServerPhysicsPause();

    @Unique
    private Set<String> loadedLevels = new HashSet<>();

    @Unique
    private final Map<String, ServerLevel> dimensionToLevelMap = new HashMap<>();

    @Unique
    private WorldFluidOutflowManager fluidOutflowManager;

    @Unique
    private FractionalFluidSources fractionalFluidSources;

    @Unique
    private RetainedFluidBlockInteractions fluidBlockInteractions;

    @Inject(
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;initServer()Z"),
        method = "runServer"
    )
    private void beforeInitServer(final CallbackInfo info) {
        ValkyrienSkiesMod.setCurrentServer(MinecraftServer.class.cast(this));
    }

    @Inject(at = @At("TAIL"), method = "stopServer")
    private void afterStopServer(final CallbackInfo ci) {
        org.valkyrienskies.mod.common.networking.VsNetworkPlatform.detachAllServer();
        org.valkyrienskies.mod.common.debug.ShipDebugService.clear();
        org.valkyrienskies.mod.common.hooks.VSGameEvents.INSTANCE.getServerStopped().emit(kotlin.Unit.INSTANCE);
        org.valkyrienskies.mod.common.util.ShipShadows.clear();
        EntityShipCollisionUtils.clearSpawnGracePeriods();
        ShipPortalRegistry.clear();
        DistantShipServer.clear();
        if (LoadedMods.getImmersivePortals()) ImmersiveShipPortals.clear();
        ValkyrienSkiesMod.setCurrentServer(null);
    }

    @Nullable
    @Override
    public VsiServerShipWorld getShipObjectWorld() {
        return shipWorld;
    }

    @Nullable
    @Override
    public VsiPipeline getVsPipeline() {
        return vsPipeline;
    }

    /**
     * Create the ship world immediately after the levels are created, so that nothing can try to access the ship world
     * before it has been initialized.
     */
    @Inject(
        method = "createLevels",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getDataStorage()Lnet/minecraft/world/level/storage/DimensionDataStorage;"
        )
    )
    private void postCreateLevels(final CallbackInfo ci) {
        // Register blocks
        if (!MassDatapackResolver.INSTANCE.getRegisteredBlocks()) {
            final List<BlockState> blockStateList = new ArrayList<>(Block.BLOCK_STATE_REGISTRY.size());
            Block.BLOCK_STATE_REGISTRY.forEach((blockStateList::add));
            MassDatapackResolver.INSTANCE.registerAllBlockStates(blockStateList);
            ValkyrienSkiesMod.getVsCore().registerBlockStates(MassDatapackResolver.INSTANCE.getBlockStateData());
        }

        // Load ship data from the world storage
        final ShipSavedData shipSavedData = overworld().getDataStorage()
            .computeIfAbsent(ShipSavedData::load, ShipSavedData.Companion::createEmpty, ShipSavedData.SAVED_DATA_ID);

        // If there was an error deserializing, re-throw it here so that the game actually crashes.
        // We would prefer to crash the game here than allow the player keep playing with everything corrupted.
        final Throwable ex = shipSavedData.getLoadingException();
        if (ex != null) {
            System.err.println("VALKYRIEN SKIES ERROR WHILE LOADING SHIP DATA");
            ex.printStackTrace();
            throw new RuntimeException(ex);
        }

        // Create ship world and VS Pipeline
        vsPipeline = shipSavedData.getPipeline();
        fluidOutflowManager = shipSavedData.getFluidOutflowManager();
        fractionalFluidSources = shipSavedData.getFractionalFluidSources();
        fluidBlockInteractions = shipSavedData.getFluidBlockInteractions();

        KrunchSupport.INSTANCE.setKrunchSupported(!vsPipeline.isUsingDummyPhysics());

        shipWorld = vsPipeline.getShipWorld();
        shipWorld.setGameServer(this);

        VSGameEvents.INSTANCE.getRegistriesCompleted().emit(Unit.INSTANCE);

        DimensionParametersResolver.Parameters params = DimensionParametersResolver.INSTANCE.getDimensionMap().get(VSGameUtilsKt.getDimensionId(overworld()));

        if (params != null) {
            getShipObjectWorld().addDimension(
                VSGameUtilsKt.getDimensionId(overworld()),
                VSGameUtilsKt.getYRange(overworld()),
                params.getGravity(),
                params.getSeaLevel(),
                params.getMaxY()
            );
        } else {
            getShipObjectWorld().addDimension(
                VSGameUtilsKt.getDimensionId(overworld()),
                VSGameUtilsKt.getYRange(overworld()),
                McMathUtilKt.getDEFAULT_WORLD_GRAVITY(),
                63.0,
                962.0
            );
        }
    }

    @Inject(
        method = "tickServer",
        at = @At("TAIL")
    )
    private void vs$flushNetworkAfterTick(final CallbackInfo ci) {
        org.valkyrienskies.mod.common.networking.VsNetworkPlatform.flushAllServer();
    }

    @Inject(method = "runServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;tickServer(Ljava/util/function/BooleanSupplier;)V",
        shift = Shift.AFTER))
    private void vs$afterServerTick(final CallbackInfo ci) {
        if (vsPipeline != null && MinecraftServer.class.cast(this).isDedicatedServer()) {
            vs$physicsPause.afterServerTick(vsPipeline);
        }
    }

    @WrapOperation(method = "tickServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;tickChildren(Ljava/util/function/BooleanSupplier;)V"))
    private void vs$tickWorlds(final MinecraftServer server, final BooleanSupplier hasTimeLeft, final Operation<Void> tick) {
        if (server.isDedicatedServer()) vs$physicsPause.beforeWorldTick(vsPipeline);
        vs$preTick();
        tick.call(server, hasTimeLeft);
        vs$postTick();
    }

    @Unique
    private void vs$preTick() {
        final Set<VsiPlayer> vsPlayers = playerList.getPlayers().stream()
            .map(VSGameUtilsKt::getPlayerWrapper).collect(Collectors.toSet());
        shipWorld.setPlayers(vsPlayers);

        // region Tell the VS world to load new levels
        final Map<String, ServerLevel> newLoadedLevels = new HashMap<>();
        for (final ServerLevel level : getAllLevels()) {
            final String dimensionId = VSGameUtilsKt.getDimensionId(level);
            newLoadedLevels.put(dimensionId, level);
            dimensionToLevelMap.put(dimensionId, level);
        }
        /*
        for (final var entry : newLoadedLevels.entrySet()) {
            if (!loadedLevels.contains(entry.getKey())) {
                final var yRange = VSGameUtilsKt.getYRange(entry.getValue());
                shipWorld.addDimension(entry.getKey(), yRange);
            }
        }
        */
        // endregion

        vsPipeline.preTickGame();

        // region Tell VS to unload deleted levels and update the loaded level set.
        // VsiServerShipWorld::removeDimension must happen after the PRE_TICK stage, otherwise the game crashes.
        for (final String oldLoadedLevelId : loadedLevels) {
            if (!newLoadedLevels.containsKey(oldLoadedLevelId)) {
                shipWorld.removeDimension(oldLoadedLevelId);
                dimensionToLevelMap.remove(oldLoadedLevelId);
            }
        }
        loadedLevels = newLoadedLevels.keySet();
        // endregion
    }

    /**
     * Tick the [shipWorld], then send voxel terrain updates for each level
     */
    @Inject(
        method = "tickChildren",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerConnectionListener;tick()V",
            shift = Shift.AFTER
        )
    )
    private void preConnectionTick(final CallbackInfo ci) {
        ChunkManagement.tickChunkLoading(shipWorld, MinecraftServer.class.cast(this));
    }

    @Shadow
    public abstract ServerLevel getLevel(ResourceKey<Level> resourceKey);

    @Shadow
    public abstract boolean isNetherEnabled();

    @Unique
    private void vs$postTick() {
        fractionalFluidSources.recoverTransfers(dimensionToLevelMap, fluidOutflowManager);
        ValkyrienSkiesMod.finishGameTick(vsPipeline.getPhysicsTicks());
        vsPipeline.postTickGame();
        fluidBlockInteractions.tick(shipWorld, dimensionToLevelMap);
        ShipFluidInteraction.prune(shipWorld);
        org.valkyrienskies.mod.common.debug.ShipDebugService.tick((MinecraftServer) (Object) this);
        EntityShipCollisionUtils.cleanupExpiredGracePeriods(((MinecraftServer) (Object) this).getTickCount());
        DistantShipServer.tick((MinecraftServer) (Object) this);
        fluidOutflowManager.tick(dimensionToLevelMap);
        fractionalFluidSources.tickSplashes(dimensionToLevelMap);
        // Only drag entities after we have updated the ship positions
        for (final ServerLevel level : getAllLevels()) {
            org.valkyrienskies.mod.common.hooks.VSGameEvents.INSTANCE.getShipPositionsUpdated().emit(level);
            EntityDragger.INSTANCE.dragEntitiesWithShips(level.getAllEntities(), false);
            EntityDragger.INSTANCE.sweepEntitiesFromShips(level);
            VanillaFluidFlowWindProvider.INSTANCE.tick(level);
            if (LoadedMods.getWeather2())
                Weather2Compat.INSTANCE.tick(level);
        }

        //TODO must reimplement
        // handleShipPortals();
    }

    @Unique
    private void handleShipPortals() {
        // Teleport ships that touch portals
        final ArrayList<LoadedServerShip> loadedShipsCopy = new ArrayList<>(shipWorld.getLoadedShips());
        for (final LoadedServerShip shipObject : loadedShipsCopy) {
            if (!ShipSettingsKt.getSettings(shipObject).getChangeDimensionOnTouchPortals()) {
                // Only send ships through portals if it's enabled in settings
                continue;
            }
            final ServerLevel level = dimensionToLevelMap.get(shipObject.getChunkClaimDimension());
            final Vector3dc shipPos = shipObject.getTransform().getPositionInWorld();
            final double bbRadius = 0.5;
            final BlockPos blockPos = BlockPos.containing(shipPos.x() - bbRadius, shipPos.y() - bbRadius, shipPos.z() - bbRadius);
            final BlockPos blockPos2 = BlockPos.containing(shipPos.x() + bbRadius, shipPos.y() + bbRadius, shipPos.z() + bbRadius);
            // Only run this code if the chunks between blockPos and blockPos2 are loaded
            if (level.hasChunksAt(blockPos, blockPos2)) {
                ((VsiLoadedServerShip) shipObject).decayPortalCoolDown();

                final BlockPos.MutableBlockPos mutableBlockPos = new BlockPos.MutableBlockPos();
                for (int i = blockPos.getX(); i <= blockPos2.getX(); ++i) {
                    for (int j = blockPos.getY(); j <= blockPos2.getY(); ++j) {
                        for (int k = blockPos.getZ(); k <= blockPos2.getZ(); ++k) {
                            mutableBlockPos.set(i, j, k);
                            final BlockState blockState = level.getBlockState(mutableBlockPos);
                            if (blockState.getBlock() == Blocks.NETHER_PORTAL) {
                                // Handle nether portal teleport
                                if (!((VsiLoadedServerShip) shipObject).isOnPortalCoolDown()) {
                                    // Move the ship between dimensions
                                    final ServerLevel destLevel = getLevel(level.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER);
                                    // TODO: Do we want portal time?
                                    if (destLevel != null && isNetherEnabled()) { // && this.portalTime++ >= i) {
                                        level.getProfiler().push("portal");
                                        shipChangeDimension(level, destLevel, mutableBlockPos, shipObject);
                                        level.getProfiler().pop();
                                    }
                                }
                                ((VsiLoadedServerShip) shipObject).handleInsidePortal();
                            } else if (blockState.getBlock() == Blocks.END_PORTAL) {
                                // Handle end portal teleport
                                final ServerLevel destLevel = level.getServer().getLevel(level.dimension() == Level.END ? Level.OVERWORLD : Level.END);
                                if (destLevel == null) {
                                    return;
                                }
                                shipChangeDimension(level, destLevel, null, shipObject);
                            }
                        }
                    }
                }
            }
        }
    }

    @Unique
    private void shipChangeDimension(@NotNull final ServerLevel srcLevel, @NotNull final ServerLevel destLevel, @Nullable final BlockPos portalEntrancePos, @NotNull final LoadedServerShip shipObject) {
        final PortalInfo
            portalInfo = findDimensionEntryPoint(srcLevel, destLevel, portalEntrancePos, shipObject.getTransform().getPositionInWorld());
        if (portalInfo == null) {
            // Getting portal info failed? Don't teleport.
            return;
        }
        final ShipTeleportData shipTeleportData = ValkyrienSkiesMod.getVsCore().newShipTeleportData(
            VectorConversionsMCKt.toJOML(portalInfo.pos),
            shipObject.getTransform().getShipToWorldRotation(),
            new Vector3d(),
            new Vector3d(),
            VSGameUtilsKt.getDimensionId(destLevel),
            null,
            null
        );
        shipWorld.teleportShip(shipObject, shipTeleportData);
    }

    @Unique
    @Nullable
    private PortalInfo findDimensionEntryPoint(@NotNull final ServerLevel srcLevel, @NotNull final ServerLevel destLevel, @Nullable final BlockPos portalEntrancePos, @NotNull final Vector3dc shipPos) {
        final boolean bl = srcLevel.dimension() == Level.END && destLevel.dimension() == Level.OVERWORLD;
        final boolean bl2 = destLevel.dimension() == Level.END;
        final Vec3 deltaMovement = Vec3.ZERO;
        final EntityDimensions entityDimensions = new EntityDimensions(1.0f, 1.0f, true);
        if (bl || bl2) {
            final BlockPos blockPos = bl2 ? ServerLevel.END_SPAWN_POINT : destLevel.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, destLevel.getSharedSpawnPos());
            return new PortalInfo(new Vec3((double)blockPos.getX() + 0.5, blockPos.getY(), (double)blockPos.getZ() + 0.5), deltaMovement, 0f, 0f);
        }
        final boolean bl3 = destLevel.dimension() == Level.NETHER;
        if (srcLevel.dimension() != Level.NETHER && !bl3) {
            return null;
        }
        final WorldBorder worldBorder = destLevel.getWorldBorder();
        final double d = DimensionType.getTeleportationScale(srcLevel.dimensionType(), destLevel.dimensionType());
        final BlockPos blockPos2 = worldBorder.clampToBounds(shipPos.x() * d, shipPos.y(), shipPos.z() * d);
        return this.getExitPortal(destLevel, blockPos2, bl3, worldBorder).map(foundRectangle -> {
            final Vec3 vec3;
            final Direction.Axis axis;
            if (portalEntrancePos != null) {
                final BlockState blockState = srcLevel.getBlockState(portalEntrancePos);
                if (blockState.hasProperty(BlockStateProperties.HORIZONTAL_AXIS)) {
                    axis = blockState.getValue(BlockStateProperties.HORIZONTAL_AXIS);
                    final BlockUtil.FoundRectangle foundRectangle2 =
                        BlockUtil.getLargestRectangleAround(portalEntrancePos, axis, 21, Direction.Axis.Y, 21,
                            blockPos -> srcLevel.getBlockState(blockPos) == blockState);
                    vec3 = this.getRelativePortalPosition(axis, foundRectangle2, entityDimensions,
                        VectorConversionsMCKt.toMinecraft(shipPos));
                } else {
                    axis = Direction.Axis.X;
                    vec3 = new Vec3(0.5, 0.0, 0.0);
                }
            } else {
                axis = Direction.Axis.X;
                vec3 = new Vec3(0.5, 0.0, 0.0);
            }
            return valkyrienskies$createPortalInfo(destLevel, foundRectangle, axis, vec3, entityDimensions, deltaMovement, 0.0f, 0.0f);
        }).orElse(null);
    }

    @Unique
    private static PortalInfo valkyrienskies$createPortalInfo(ServerLevel serverLevel, BlockUtil.FoundRectangle foundRectangle,
        Direction.Axis axis, Vec3 vec3, EntityDimensions entityDimensions, Vec3 vec32, float f, float g) {
        BlockPos blockPos = foundRectangle.minCorner;
        BlockState blockState = serverLevel.getBlockState(blockPos);
        Direction.Axis axis2 = (Direction.Axis)blockState.getOptionalValue(BlockStateProperties.HORIZONTAL_AXIS).orElse(
            Axis.X);
        double d = (double)foundRectangle.axis1Size;
        double e = (double)foundRectangle.axis2Size;
        int i = axis == axis2 ? 0 : 90;
        Vec3 vec33 = axis == axis2 ? vec32 : new Vec3(vec32.z, vec32.y, -vec32.x);
        double h = (double)entityDimensions.width / (double)2.0F + (d - (double)entityDimensions.width) * vec3.x();
        double j = (e - (double)entityDimensions.height) * vec3.y();
        double k = (double)0.5F + vec3.z();
        boolean bl = axis2 == Axis.X;
        Vec3 vec34 = new Vec3((double)blockPos.getX() + (bl ? h : k), (double)blockPos.getY() + j, (double)blockPos.getZ() + (bl ? k : h));
        Vec3 vec35 = valkyrienskies$findCollisionFreePosition(vec34, serverLevel, entityDimensions);
        return new PortalInfo(vec35, vec33, f + (float)i, g);
    }

    @Unique
    private static Vec3 valkyrienskies$findCollisionFreePosition(Vec3 vec3, ServerLevel serverLevel, EntityDimensions entityDimensions) {
        if (!(entityDimensions.width > 4.0F) && !(entityDimensions.height > 4.0F)) {
            double d = (double)entityDimensions.height / (double)2.0F;
            Vec3 vec32 = vec3.add((double)0.0F, d, (double)0.0F);
            VoxelShape voxelShape = Shapes.create(
                AABB.ofSize(vec32, (double)entityDimensions.width, (double)0.0F, (double)entityDimensions.width).expandTowards((double)0.0F, (double)1.0F, (double)0.0F).inflate(1.0E-6));
            Optional<Vec3> optional = serverLevel.findFreePosition(null, voxelShape, vec32, (double)entityDimensions.width, (double)entityDimensions.height, (double)entityDimensions.width);
            Optional<Vec3> optional2 = optional.map((vec3x) -> vec3x.subtract((double)0.0F, d, (double)0.0F));
            return (Vec3)optional2.orElse(vec3);
        } else {
            return vec3;
        }
    }

    @Unique
    private Vec3 getRelativePortalPosition(final Direction.Axis axis, final BlockUtil.FoundRectangle foundRectangle, final EntityDimensions entityDimensions, final Vec3 position) {
        return PortalShape.getRelativePosition(foundRectangle, axis, position, entityDimensions);
    }

    @Unique
    private Optional<FoundRectangle> getExitPortal(final ServerLevel serverLevel, final BlockPos blockPos, final boolean bl, final WorldBorder worldBorder) {
        return serverLevel.getPortalForcer().findPortalAround(blockPos, bl, worldBorder);
    }

    @Inject(
        method = "stopServer",
        at = @At("HEAD")
    )
    private void preStopServer(final CallbackInfo ci) {
        org.valkyrienskies.mod.common.assembly.ShipWelder.cancelAll(MinecraftServer.class.cast(this));
        org.valkyrienskies.mod.common.item.DebugGravitron.releaseAll(MinecraftServer.class.cast(this));
        if (vsPipeline != null) {
            vsPipeline.setDeleteResources(true);
            vsPipeline.setArePhysicsRunning(true);
        }

        // Remove all ship chunk tickets before Minecraft's shutdown loop, otherwise the
        // while(hasWork()) loop in stopServer() hangs forever because shipyard ChunkHolders
        // remain in updatingChunkMap and are never scheduled for dropping.
        if (shipWorld != null) {
            for (final LoadedServerShip ship : shipWorld.getLoadedShips()) {
                final ServerLevel level = dimensionToLevelMap.get(ship.getChunkClaimDimension());
                if (level != null) {
                    ship.getActiveChunksSet().forEach((final int x, final int z) -> {
                        final ChunkPos cp = new ChunkPos(x, z);
                        // Remove the SHIP_CHUNK ticket (radius-0, level 33)
                        level.getChunkSource().removeRegionTicket(
                            org.valkyrienskies.mod.common.world.VSTicketType.SHIP_CHUNK, cp, 0, cp);
                        // Also remove any legacy FORCED tickets in case they exist
                        level.getChunkSource().updateChunkForced(cp, false);
                    });
                }
            }
        }

        ChunkManagement.clearPendingState();
        DistantShipServer.clear();
    }

    // Only clear these after stopping the server so we can use them when saving
    @Inject(
        method = "stopServer",
        at = @At("RETURN")
    )
    private void postStopServer(final CallbackInfo ci) {
        if (shipWorld == null) return;
        ShipFluidInteraction.clear(shipWorld);
        fluidOutflowManager.clearVisuals(dimensionToLevelMap);
        dimensionToLevelMap.clear();
        shipWorld.destroyWorld();
        shipWorld.setGameServer(null);
        shipWorld = null;
    }

    @NotNull
    private ServerLevel getLevelFromDimensionId(@NotNull final String dimensionId) {
        return dimensionToLevelMap.get(dimensionId);
    }

    @NotNull
    @Override
    public VsiFluidSourceWithdrawalResult applyFluidSourceWithdrawal(
        @NotNull final VsiFluidSourceWithdrawal withdrawal
    ) {
        return FluidSourceWithdrawalHandler.apply(
            dimensionToLevelMap.get(withdrawal.getDimensionId()),
            withdrawal
        );
    }

    @Nullable
    @Override
    public VsiFluidSourceObservation observeFluidSource(@NotNull final VsiFluidSourceWithdrawal withdrawal) {
        return FluidSourceWithdrawalHandler.observe(dimensionToLevelMap.get(withdrawal.getDimensionId()), withdrawal);
    }

    @Nullable
    @Override
    public VsiFluidSourceObservation observeFluidSource(@NotNull final String dimensionId,
                                                       final int x, final int y, final int z) {
        return FluidSourceWithdrawalHandler.observe(dimensionToLevelMap.get(dimensionId), x, y, z);
    }

    @Override
    public boolean serviceFluidOutflowPressure() {
        fractionalFluidSources.recoverTransfers(dimensionToLevelMap, fluidOutflowManager);
        return fluidOutflowManager.servicePressure(dimensionToLevelMap);
    }

    @Nullable
    @Override
    public FractionalFluidSources getFractionalFluidSources() {
        return fractionalFluidSources;
    }

    @Override
    public RetainedFluidBlockInteractions getFluidBlockInteractions() {
        return fluidBlockInteractions;
    }

    @Override
    public void onFluidGameplaySnapshot(
        final VsiFluidGameplaySnapshot snapshot) {
        fluidBlockInteractions.onSnapshot(snapshot);
    }

    @Override
    public WorldFluidOutflowManager getFluidOutflowManager() {
        return fluidOutflowManager;
    }

    @Override
    public void beforeShipDeletion(@NotNull final org.valkyrienskies.core.api.ships.ServerShip ship) {
        FractionalFluidLifecycle.releaseShip(
            fractionalFluidSources, dimensionToLevelMap, fluidOutflowManager, ship);
        DistantShipServer.onShipDeleted(ship.getId());
    }

    @NotNull
    @Override
    public VsiFluidOutflowResult applyFluidOutflow(
        @NotNull final VsiFluidOutflow outflow
    ) {
        return fluidOutflowManager.enqueue(
            dimensionToLevelMap.get(outflow.getDimensionId()),
            outflow
        );
    }

    @Override
    public void validateTerrainTransfer(
        @NotNull final IShipActiveChunksSet shipChunks,
        @NotNull final String srcDimension,
        @NotNull final String destDimension
    ) {
        prepareTerrainTransfer(shipChunks, srcDimension, destDimension);
    }

    @Override
    public void moveTerrainAcrossDimensions(
        @NotNull final IShipActiveChunksSet shipChunks,
        @NotNull final String srcDimension,
        @NotNull final String destDimension
    ) {
        prepareTerrainTransfer(shipChunks, srcDimension, destDimension).getMove().run();
    }

    @Override
    public @NotNull VsiTerrainTransfer prepareTerrainTransfer(
        @NotNull final IShipActiveChunksSet shipChunks,
        @NotNull final String srcDimension,
        @NotNull final String destDimension
    ) {
        final ServerLevel srcLevel = getLevelFromDimensionId(srcDimension);
        final ServerLevel destLevel = getLevelFromDimensionId(destDimension);
        if (srcLevel == null || destLevel == null) {
            throw new VsiTerrainTransferException("Cannot transfer ship terrain from " + srcDimension + " to " + destDimension);
        }
        final List<LevelChunk> sources = new ArrayList<>();
        final List<ProtoChunk> copies = new ArrayList<>();
        final int offsetY;
        try {
            shipChunks.forEach((final int x, final int z) -> sources.add(srcLevel.getChunk(x, z)));
            offsetY = ShipChunkTransfer.offsetY(sources, destLevel);
            for (final LevelChunk source : sources) {
                copies.add(ShipChunkTransfer.copyAsProtoChunk(source, destLevel, offsetY));
            }
        } catch (final VsiTerrainTransferException ex) {
            throw ex;
        } catch (final RuntimeException ex) {
            throw new VsiTerrainTransferException("Could not copy ship terrain to " + destDimension + ": " + ex.getMessage(), ex);
        }
        return new VsiTerrainTransfer(offsetY, () -> {
            if (shipWorld != null) {
                for (final LevelChunk source : sources) {
                    final ChunkPos pos = source.getPos();
                    final var ship = shipWorld.getAllShips().getByChunkPos(pos.x, pos.z, srcDimension);
                    if (ship != null) {
                        ShipModelOffset.shiftHeight(ship, offsetY);
                        DistantShipServer.onShipDimensionChanged(ship.getId());
                        break;
                    }
                }
            }

            try (final FractionalFluidTransferScope transfer =
                     FractionalFluidLifecycle.beginDimensionMove(srcLevel, destLevel, shipChunks, offsetY)) {
                for (final ProtoChunk copy : copies) {
                    final ChunkPos pos = copy.getPos();
                    ((VSServerLevel) destLevel).removeChunk(pos.x, pos.z);
                    ((VSLevelChunk) destLevel.getChunk(pos.x, pos.z)).copyChunkFromOtherDimension(copy);
                }
                for (final LevelChunk source : sources) {
                    final ChunkPos pos = source.getPos();
                    ((VSLevelChunk) source).clearChunk();
                    srcLevel.getChunkSource().updateChunkForced(pos, false);
                    ((VSServerLevel) srcLevel).removeChunk(pos.x, pos.z);
                }
                if (transfer != null) transfer.complete();
            }
        });
    }
}
