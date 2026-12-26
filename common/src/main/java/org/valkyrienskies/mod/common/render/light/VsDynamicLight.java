package org.valkyrienskies.mod.common.render.light;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;

import com.mojang.blaze3d.systems.RenderSystem;

import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.ShipImage;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.compat.sodium.shader.VsComputeSupport;
import org.valkyrienskies.mod.compat.sodium.shader.VsGpuLightFlood;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipBiomeColorStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipEmitterList;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipLightStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipOccluderList;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipVoxelCache;
import org.valkyrienskies.mod.compat.sodium.shader.VsVertexFlagPacker;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.sodium.shader.VsWorldFromShipLightStorage;

public final class VsDynamicLight {
    private static final java.util.concurrent.atomic.AtomicLong LIGHTING_REVISION =
        new java.util.concurrent.atomic.AtomicLong();

    public static final int LIGHT_SECTIONS_TEXTURE_UNIT = 6;
    public static final int LIGHT_LUT_TEXTURE_UNIT = 7;
    public static final int BIOME_SECTIONS_TEXTURE_UNIT = 8;
    public static final int BIOME_LUT_TEXTURE_UNIT = 9;
    public static final int WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT = 10;
    public static final int WORLD_FROM_SHIP_LUT_TEXTURE_UNIT = 11;
    public static final int SHIP_EMITTER_LIST_TEXTURE_UNIT = 12;
    public static final int SHIP_OCCLUDER_LIST_TEXTURE_UNIT = 13;

    private static VsShipLightStorage lightStorage;
    private static VsShipBiomeColorStorage biomeStorage;
    private static VsWorldFromShipLightStorage worldFromShipStorage;
    private static VsShipEmitterList shipEmitterList;
    /** populateLightSectionStorage's requests, as VsShipLightStorage.addSections lists them. */
    private static final it.unimi.dsi.fastutil.ints.IntArrayList LIGHT_BOXES = new it.unimi.dsi.fastutil.ints.IntArrayList();
    private static VsShipOccluderList shipOccluderList;
    private static final ShipGeometryCache<double[]> EMITTERS = new ShipGeometryCache<>();
    private static final ShipLightFrameCache WORLD_LIGHT_FRAME = new ShipLightFrameCache();
    private record WorldLightShip(ClientShip ship, ShipImage image) { }
    private static final java.util.ArrayList<WorldLightShip> WORLD_LIGHT_SHIPS = new java.util.ArrayList<>();
    private static VsGpuLightFlood gpuLightFlood;
    /**
     * Per-ship voxel lists, shared by both paths. The block scan is the expensive half of projecting
     * a ship into world lighting, and a ship's blocks only change when someone edits them, so both
     * the compute flood and the CPU BFS read it from here rather than rescanning per frame.
     */
    private static VsShipVoxelCache shipVoxelCache;
    /** Last render-thread answer from {@link #isGpuFloodActive}, readable from any thread. */
    private static volatile boolean gpuFloodActive = false;

    private VsDynamicLight() {
    }

    public static VsShipLightStorage getLightStorage() {
        if (lightStorage == null) {
            lightStorage = new VsShipLightStorage();
        }
        return lightStorage;
    }

    public static VsShipBiomeColorStorage getBiomeStorage() {
        if (biomeStorage == null) {
            biomeStorage = new VsShipBiomeColorStorage();
        }
        return biomeStorage;
    }

    public static VsWorldFromShipLightStorage getWorldFromShipStorage() {
        if (worldFromShipStorage == null) {
            worldFromShipStorage = new VsWorldFromShipLightStorage();
        }
        return worldFromShipStorage;
    }

    public static VsShipEmitterList getShipEmitterList() {
        if (shipEmitterList == null) {
            shipEmitterList = new VsShipEmitterList();
        }
        return shipEmitterList;
    }

    public static VsShipOccluderList getShipOccluderList() {
        if (shipOccluderList == null) {
            shipOccluderList = new VsShipOccluderList();
        }
        return shipOccluderList;
    }

    public static VsShipVoxelCache getShipVoxelCache() {
        if (shipVoxelCache == null) {
            shipVoxelCache = new VsShipVoxelCache();
        }
        return shipVoxelCache;
    }

    public static VsGpuLightFlood getGpuLightFlood() {
        if (gpuLightFlood == null) {
            gpuLightFlood = new VsGpuLightFlood();
        }
        return gpuLightFlood;
    }

    /**
     * Whether the ship-to-world flood runs in compute shaders. False sends every caller down the
     * original CPU BFS in {@link VsWorldFromShipLightStorage}, which stays fully functional.
     *
     * <p>The GL capability probe is context-local, so off the render thread this answers with the
     * last value the render thread computed. Chunk meshing threads ask via
     * {@link #shipToWorldBlockLightAt} and only need to know which storage holds live data.
     */
    public static boolean isGpuFloodActive() {
        if (!RenderSystem.isOnRenderThread()) {
            return gpuFloodActive;
        }
        final boolean active = VSGameConfig.CLIENT.isShipToWorldLightingEnabled() && canUseCompute();
        gpuFloodActive = active;
        return active;
    }

    /** Whether ships' light can be worked out in compute shaders at all, whatever the settings. Render thread only. */
    public static boolean canUseCompute() {
        return VsComputeSupport.isAvailable() && !getGpuLightFlood().isBroken();
    }

    /**
     * Whether ships' light is this frame only what each ship makes of it alone, on its own grid (VsShipShade), without the flood
     * through the world around them: gpuDynamicLightFlood is off.
     */
    public static boolean isWithoutFlood() {
        return isGpuFloodActive() && getGpuLightFlood().isWithoutFlood();
    }

    /**
     * Whether the GPU flood carries sky light with ships in the way (shipsBlockWorldLight). It then shades what ships
     * cover from the sky the way vanilla's own sky light would, which supersedes the top-down ship shadow map.
     */
    public static boolean isSkyFlooded() {
        return isGpuFloodActive() && VSGameConfig.CLIENT.getShipsBlockWorldLight();
    }

    /**
     * Whether the flood grid is authoritative this frame, i.e. whether the shaders may treat "no section
     * here" as "no ship light here". False on the CPU path and whenever the compute passes were skipped.
     */
    public static boolean isFloodGridValid() {
        return isGpuFloodActive() && getGpuLightFlood().isGridValid();
    }

    /**
     * Ship-emitter contribution to a world block's block light, for entity and block-entity
     * brightness.
     *
     * <p>On the CPU path this is the exact flooded value. On the GPU path the flood lives only in GPU
     * memory, so it falls back to the emitter list's distance falloff — the same curve the fragment
     * shaders draw in open air, without occlusion. Reading the real grid back would stall the
     * pipeline every time an entity asked how bright it is.
     */
    public static int shipToWorldBlockLightAt(final BlockPos pos) {
        if (isGpuFloodActive()) {
            return getShipEmitterList()
                .maxLightAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        }
        return getWorldFromShipStorage().getBlockLightAt(pos);
    }

    public static void deleteStorages() {
        EMITTERS.clear();
        WORLD_LIGHT_FRAME.clear();
        WORLD_LIGHT_SHIPS.clear();
        ShipShadowRenderer.delete();
        if (gpuLightFlood != null) {
            gpuLightFlood.delete();
            gpuLightFlood = null;
        }
        if (shipVoxelCache != null) {
            shipVoxelCache.delete();
            shipVoxelCache = null;
        }
        if (biomeStorage != null) {
            biomeStorage.delete();
            biomeStorage = null;
        }
        if (lightStorage != null) {
            lightStorage.delete();
            lightStorage = null;
        }
        if (worldFromShipStorage != null) {
            worldFromShipStorage.delete();
            worldFromShipStorage = null;
        }
        if (shipEmitterList != null) {
            shipEmitterList.delete();
            shipEmitterList = null;
        }
        if (shipOccluderList != null) {
            shipOccluderList.delete();
            shipOccluderList = null;
        }
    }

    public static void invalidateShipEmitters(final long shipId) {
        invalidateLightingRevision();
        EMITTERS.invalidate(shipId);
        ShipShadowRenderer.invalidate(shipId);
        if (worldFromShipStorage != null) worldFromShipStorage.invalidateShipGeometry(shipId);
        if (shipVoxelCache != null) shipVoxelCache.invalidate(shipId);
    }

    public static void invalidateLightingRevision() {
        LIGHTING_REVISION.incrementAndGet();
    }

    public static long lightingRevision() {
        return LIGHTING_REVISION.get();
    }

    public static void invalidateLightSection(final long section) {
        if (lightStorage != null) lightStorage.invalidateSection(section);
    }

    public static void releaseDisabledResources() {
        if (!VSGameConfig.CLIENT.getDynamicShipLighting() && lightStorage != null) {
            lightStorage.delete();
            lightStorage = null;
        }
        if (!VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) {
            EMITTERS.clear();
            if (worldFromShipStorage != null) {
                worldFromShipStorage.delete();
                worldFromShipStorage = null;
            }
            if (shipEmitterList != null) {
                shipEmitterList.delete();
                shipEmitterList = null;
            }
            if (shipOccluderList != null) {
                shipOccluderList.delete();
                shipOccluderList = null;
            }
        }
    }

    /** Prepare one light list for all ship and world render paths. */
    public static void prepareFrame(final ClientLevel level) {
        // Read off the render thread by the chunk meshers; see VsVertexFlagPacker.irisOwnsTerrain.
        VsVertexFlagPacker.irisOwnsTerrain =
            LoadedMods.getIris() && org.valkyrienskies.mod.compat.iris.IrisCompat.hasTerrainShaderOverride();
        ShipRenderConfig.update(level);
        releaseDisabledResources();
        ShipShadowRenderer.prepare(level);
        if (level == null || !VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) return;
        EMITTERS.beginFrame(level);
        final VsShipEmitterList list = getShipEmitterList();
        final Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        list.beginFrame(camera.x, camera.y, camera.z);
        if (level != null) {
            final String dimension = VSGameUtilsKt.getDimensionId(level);
            for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
                if (!dimension.equals(ship.getChunkClaimDimension())) continue;
                final double[] positions = EMITTERS.get(ship.getId(), ship.getShipAABB(),
                    ship.getActiveChunksSet(), () -> VsShipEmitterList.scanShipEmitters(level, ship));
                if (positions.length == 0) continue;
                for (final ShipImage image : ShipImage.of(level, ship)) list.appendShipEmitters(image, positions);
            }
        }
        EMITTERS.endFrame();
        list.settle();
    }

    /** Binds the list of ships' lamps for the chunk shaders, which only read it where there are no compute shaders to flood their light. */
    public static void bindEmittersForChunks(final int unit) {
        if (!isGpuFloodActive()) getShipEmitterList().bind(unit);
    }

    public static void populateWorldLightForBatched(final ClientLevel level) {
        if (level == null || !VSGameConfig.CLIENT.getDynamicShipLighting()) {
            return;
        }
        // Sodium collects world light for every ship on the client tick.
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) return;
        final VsShipLightStorage light = getLightStorage();
        light.beginFrame();
        light.beginSettleTick(level.getGameTime(), level.getLightEngine().hasLightWork());
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!ShipRendererKt.getUsesBatchedRenderer(ship)) {
                continue;
            }
            final AABBdc aabb = ship.getRenderAABB();
            if (aabb != null) {
                if (light.shipNeedsResettle(ship.getId())) {
                    light.markAabbDirty(
                        aabb.minX(), aabb.minY(), aabb.minZ(),
                        aabb.maxX(), aabb.maxY(), aabb.maxZ());
                }
                light.requestSectionsInAabb(level,
                    aabb.minX(), aabb.minY(), aabb.minZ(),
                    aabb.maxX(), aabb.maxY(), aabb.maxZ());
            }
        }
        light.pruneUnused();
        light.upload();
    }

    /**
     * Rebuilds the ship-to-world storage and the per-frame occluder list. The emitter list is
     * {@link #prepareFrame}'s, which every renderer runs each frame.
     *
     * <p>Nothing here touches Sodium, so both the 0.5-era and the 0.9 compat layers call straight into
     * it rather than each keeping their own copy of the traversal.
     *
     * @param filter decides by its world box which ships contribute this frame, or which pieces of a split one;
     *               {@code null} means all of them. The Sodium-generation-specific callers pass a frustum test built
     *               from their own viewport type, which is the only part of this that differs between them.
     */
    public static void populateWorldFromShipsForFrame(final ClientLevel level,
        final Predicate<AABBdc> filter) {
        if (!VSGameConfig.CLIENT.isShipToWorldLightingEnabled() || level == null) {
            return;
        }
        final VsWorldFromShipLightStorage storage = getWorldFromShipStorage();
        final VsShipOccluderList occluders = getShipOccluderList();

        if (isGpuFloodActive()) {
            // CPU half only. The compute dispatch waits for the world light storage, which the
            // caller populates next; see dispatchGpuLightFlood.
            WORLD_LIGHT_FRAME.clear();
            getGpuLightFlood().prepare(level,
                VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips(), filter,
                getShipVoxelCache(), storage, occluders);
            uploadOccluders(occluders);
            return;
        }

        // The CPU flood is reused as is while no ship moved, changed or came into view.
        final long revision = lightingRevision();
        WORLD_LIGHT_SHIPS.clear();
        WORLD_LIGHT_FRAME.begin(level, storage, revision);
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            for (final ShipImage image : ShipImage.of(level, ship)) {
                if (filter != null && (image.bounds() == null || !filter.test(image.bounds()))) continue;
                WORLD_LIGHT_SHIPS.add(new WorldLightShip(ship, image));
                WORLD_LIGHT_FRAME.add(ship, ship.getId(), ship.getShipAABB(), image.shipToWorld(), image.planes(),
                    ship.getActiveChunksSet());
            }
        }
        if (WORLD_LIGHT_FRAME.finish() && storage.canReuseUnchangedFrame() && revision == lightingRevision()) {
            return;
        }

        final VsShipVoxelCache cache = getShipVoxelCache();
        storage.setGpuMode(false);
        storage.beginFrame();
        cache.beginFrame();
        occluders.beginFrame();
        // Every ship's hull goes into the grid before any light is flooded through it. Flooding ship by ship let a
        // ship's light through every hull marked after it, so whether one ship blocked another's light came down to
        // the order the ships were listed in.
        for (final WorldLightShip lit : WORLD_LIGHT_SHIPS) {
            storage.markShipVoxels(level, lit.ship(), lit.image(), cache, null);
            final int index = occluders.indexForShip(lit.ship().getId(), ShipImage.count(level, lit.ship())) + lit.image().index();
            final VsShipVoxelCache.ShipVoxels voxels = cache.get(level, lit.ship());
            if (voxels != null) occluders.add(lit.ship().getId(), index, lit.image(), voxels);
        }
        storage.runQueuedBfs(level);
        cache.pruneUnused();
        storage.pruneUnused();
        storage.upload();
        uploadOccluders(occluders);
        WORLD_LIGHT_FRAME.commit(storage.canReuseUnchangedFrame() && revision == lightingRevision());
    }

    private static void uploadOccluders(final VsShipOccluderList occluders) {
        final Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        occluders.upload(camera.x, camera.y, camera.z);
    }

    /**
     * Runs the compute passes, once {@link #populateLightSectionStorage} has uploaded the world
     * terrain opacity the flood reads. A no-op on the CPU path.
     */
    public static void dispatchGpuLightFlood() {
        if (!isGpuFloodActive()) {
            return;
        }
        getGpuLightFlood().dispatch(getWorldFromShipStorage(), getLightStorage());
    }

    public static void populateLightSectionStorage(final ClientLevel level) {
        final boolean gpuFlood = isGpuFloodActive();
        if (level == null || (!VSGameConfig.CLIENT.getDynamicShipLighting() && !gpuFlood)) {
            releaseDisabledResources();
            return;
        }
        final VsShipLightStorage storage = getLightStorage();
        LIGHT_BOXES.clear();
        storage.beginSettleTick(level.getGameTime(), level.getLightEngine().hasLightWork());
        if (VSGameConfig.CLIENT.getDynamicShipLighting()) {
            for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
                boolean asked = false, resettle = false;
                for (final ShipImage image : ShipImage.of(level, ship)) {
                    final AABBdc aabb = image.bounds();
                    if (aabb == null) {
                        continue;
                    }
                    if (!asked) {
                        asked = true;
                        resettle = storage.shipNeedsResettle(ship.getId());
                    }
                    if (resettle) {
                        storage.markAabbDirty(
                            aabb.minX(), aabb.minY(), aabb.minZ(),
                            aabb.maxX(), aabb.maxY(), aabb.maxZ());
                    }
                    VsShipLightStorage.addSections(LIGHT_BOXES,
                        aabb.minX(), aabb.minY(), aabb.minZ(),
                        aabb.maxX(), aabb.maxY(), aabb.maxZ());
                }
            }
        }
        if (gpuFlood) {
            // The flood needs world terrain opacity everywhere a ship emitter can reach. Requesting
            // it here rather than inside the flood keeps this storage's cross-frame cache intact —
            // requesting after the prune would have it re-collected from scratch every frame.
            final DoubleArrayList regions = getGpuLightFlood().floodRegions();
            for (int i = 0; i + 5 < regions.size(); i += 6) {
                VsShipLightStorage.addSections(LIGHT_BOXES,
                    regions.getDouble(i), regions.getDouble(i + 1), regions.getDouble(i + 2),
                    regions.getDouble(i + 3), regions.getDouble(i + 4), regions.getDouble(i + 5));
            }
        }
        storage.requestAll(level, LIGHT_BOXES);
        storage.upload();
    }

    public static void populateBiomeSectionStorage(final ClientLevel level) {
        if (level == null || !VSGameConfig.CLIENT.getDynamicShipBiomeTinting()) {
            if (biomeStorage != null) {
                biomeStorage.delete();
                biomeStorage = null;
            }
            return;
        }
        final VsShipBiomeColorStorage storage = getBiomeStorage();
        storage.beginFrame();
        for (final ClientShip ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            // Sampling the colours of a section takes hundreds of biome lookups, and few ships have any grass, leaves or water.
            if (shipVoxelCache != null && !shipVoxelCache.takesTint(ship.getId())) continue;
            for (final ShipImage image : ShipImage.of(level, ship)) {
                final AABBdc aabb = image.bounds();
                if (aabb == null) {
                    continue;
                }
                storage.requestSectionsInAabb(level,
                    aabb.minX(), aabb.minY(), aabb.minZ(),
                    aabb.maxX(), aabb.maxY(), aabb.maxZ());
            }
        }
        storage.pruneUnused();
        storage.upload();
    }
}
