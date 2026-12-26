package org.valkyrienskies.mod.compat.sodium;

import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.gl.shader.GlProgram;
import me.jellysquid.mods.sodium.client.gl.shader.GlShader;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderConstants;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderLoader;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderType;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import me.jellysquid.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import me.jellysquid.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import me.jellysquid.mods.sodium.client.render.chunk.map.ChunkStatus;
import me.jellysquid.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderBindingPoints;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import me.jellysquid.mods.sodium.client.render.viewport.CameraTransform;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import me.jellysquid.mods.sodium.client.render.texture.SpriteUtil;
import me.jellysquid.mods.sodium.client.util.iterator.ByteIterator;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.mixin.accessors.client.render.LightTextureAccessor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderParser;
import org.valkyrienskies.mod.client.render.ShipMaterialStack;
import org.valkyrienskies.mod.client.render.ShipMaterials;
import org.valkyrienskies.mod.common.render.batched.ShipMaterialUniforms;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4d;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer;
import org.valkyrienskies.mod.common.render.batched.ShipMaskBindings;
import org.valkyrienskies.mod.common.render.batched.ShipMaskTarget;
import org.valkyrienskies.mod.client.render.ShipMaskTerrain;
import org.valkyrienskies.mod.api.render.ShipGeometryMask;
import org.valkyrienskies.mod.common.render.batched.ShipSectionMesh;
import org.valkyrienskies.mod.common.render.light.ShipShadowRenderer;
import org.valkyrienskies.mod.common.render.batched.ShipRenderFrustum;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.common.render.light.ShipLightFrameCache;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.hooks.VSGameEvents.ShipRenderEventSodium;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.sodium.light.VsShipBiomeColorStorage;
import org.valkyrienskies.mod.compat.sodium.light.VsShipEmitterList;
import org.valkyrienskies.mod.compat.sodium.light.VsShipOccluderList;
import org.valkyrienskies.mod.compat.sodium.light.VsShipLightStorage;
import org.valkyrienskies.mod.compat.sodium.light.VsWorldFromShipLightStorage;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixin.accessors.client.renderer.texture.TextureAtlasAccessor;
import org.valkyrienskies.mod.mixin.mod_compat.sodium.RenderSectionManagerAccessor;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.RenderSectionManagerDuck;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.SodiumWorldRendererDuck;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.joml.primitives.AABBdc;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;

public class SodiumCompat {
    /**
     * Composite cache key for ship shader programs. Sodium's
     * {@link ChunkShaderOptions} alone isn't enough — our shaders branch on
     * compile-time defines derived from VS config, so we need a separate
     * compiled program per combination.
     */
    private record ShaderCacheKey(ChunkShaderOptions options, int vsFeatureBits) {}

    /** Bit flags for VS-specific shader feature defines. Package-visible because
     * {@link ShipThing} needs them at construction to decide which uniforms to bind. */
    private static final int FEATURE_MATERIAL = 16;
    private static final int FEATURE_MASK = 32;
    private static final int FEATURE_PIECE = 64;
    private static ShipPhysicalPiece currentPiece;
    private static final Vector3d pieceCamera = new Vector3d();
    private static int previousPlaneTexture = -1;
    private static int maskMode;
    private static final TerrainRenderPass MASK_PASS = new TerrainRenderPass(RenderType.solid(), false, false) {
        @Override public void startDrawing() { }
        @Override public void endDrawing() { }
    };
    private static ShipMaterialStack currentMaterials;
    private static final Vector3d materialOrigin = new Vector3d();
    private static int previousMaterialTexture = -1;

    public static TerrainRenderPass drawingPass(TerrainRenderPass source) {
        if (maskMode != 0) return MASK_PASS;
        return currentMaterials != null && currentMaterials.getBlended() ? DefaultTerrainRenderPasses.TRANSLUCENT : source;
    }

    static final int FEATURE_BIOME = 1;
    static final int FEATURE_LIGHT = 2;
    static final int FEATURE_SHADE = 4;
    /** Ship FSH also queries the world-from-ship storage (populated for the
     *  world chunk shader) so ship-A voxels can shadow / illuminate ship-B. */
    static final int FEATURE_SHIP_ON_SHIP = 8;

    static Map<ShaderCacheKey, GlProgram<ShipThing>> cachedPrograms = new HashMap<>();
    private static final ThreadLocal<Matrix4f> CURRENT_TRANSFORM = new ThreadLocal<>();
    private static final ThreadLocal<Matrix4f> CURRENT_LOCAL_TO_WORLD = new ThreadLocal<>();
    private static final ThreadLocal<int[]> CURRENT_RENDER_ORIGIN = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IS_RENDERING_SHIP = ThreadLocal.withInitial(() -> false);

    // Texture units used for the ship light buffer textures.
    // Sodium uses unit 0 for the block atlas and 2 for the lightmap (LIGHT_TEXTURE_TARGET).
    // Pick free units past those.
    public static final int LIGHT_SECTIONS_TEXTURE_UNIT = 6;
    public static final int LIGHT_LUT_TEXTURE_UNIT = 7;
    public static final int BIOME_SECTIONS_TEXTURE_UNIT = 8;
    public static final int BIOME_LUT_TEXTURE_UNIT = 9;
    /** Ship voxels projected into world coords for sky-occlusion + emitter
     *  contribution on the world's chunk shader (and ship-on-ship in the ship
     *  shader). Populated by {@link VsWorldFromShipLightStorage}. */
    public static final int WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT = 10;
    public static final int WORLD_FROM_SHIP_LUT_TEXTURE_UNIT = 11;
    /** Buffer texture (RGBA32F) holding the per-frame ship-emitter list as
     *  vec4(worldX, worldY, worldZ, lightLevel) entries. Used by both the
     *  world chunk shader (ship lights world) and ship chunk shader (ship
     *  lights other ships) for sub-block-precise glow that tracks ship
     *  motion smoothly. */
    public static final int SHIP_EMITTER_LIST_TEXTURE_UNIT = 12;
    /** Buffer texture (RGBA32F) holding the per-frame ship-occluder list as
     *  vec4(worldX, worldY, worldZ, 0) entries — every solid voxel of every
     *  loaded ship. Used by the world chunk shader's per-fragment ship AO so
     *  the shadow shape follows ship rotation/translation continuously
     *  (cell-storage-based AO can only morph between cell-aligned configs). */
    public static final int SHIP_OCCLUDER_LIST_TEXTURE_UNIT = 17;

    private static VsShipBiomeColorStorage biomeStorage;
    private static final ShipLightFrameCache WORLD_LIGHT_FRAME = new ShipLightFrameCache();
    private static final ArrayList<ClientShip> WORLD_LIGHT_SHIPS = new ArrayList<>();

    private static final double WORLD_FROM_SHIP_VISIBILITY_PADDING = 32.0;

    /** Cached VS world chunk programs, keyed by sodium's render-pass options. */
    private static final Map<ChunkShaderOptions, GlProgram<WorldThing>> cachedWorldPrograms = new HashMap<>();

    public static VsShipLightStorage getLightStorage() {
        return VsDynamicLight.getLightStorage();
    }

    public static VsShipBiomeColorStorage getBiomeStorage() {
        if (biomeStorage == null) {
            biomeStorage = new VsShipBiomeColorStorage();
        }
        return biomeStorage;
    }

    public static VsWorldFromShipLightStorage getWorldFromShipStorage() {
        return VsDynamicLight.getWorldFromShipStorage();
    }

    public static VsShipEmitterList getShipEmitterList() {
        return VsDynamicLight.getShipEmitterList();
    }

    public static VsShipOccluderList getShipOccluderList() {
        return VsDynamicLight.getShipOccluderList();
    }

    public static void deleteStorages() {
        WORLD_LIGHT_FRAME.clear();
        WORLD_LIGHT_SHIPS.clear();
        cachedPrograms.values().forEach(GlProgram::delete);
        cachedPrograms.clear();
        cachedWorldPrograms.values().forEach(GlProgram::delete);
        cachedWorldPrograms.clear();
        cachedBlockAtlasTextures = null;
        if (biomeStorage != null) {
            biomeStorage.delete();
            biomeStorage = null;
        }
        VsDynamicLight.deleteStorages();
    }

    /** Update ship light before rendering, when one or more client ticks have run. */
    public static void populateWorldFromShipsForFrame(ClientLevel level) {
        populateWorldFromShipsForFrame(level, null);
    }

    public static void populateWorldFromShipsForFrame(ClientLevel level,
            Viewport viewport) {
        ShipRenderConfig.update(level);
        VsDynamicLight.releaseDisabledResources();
        if (!VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) return;
        if (level == null) return;
        VsWorldFromShipLightStorage storage = getWorldFromShipStorage();
        VsShipOccluderList occluders = getShipOccluderList();
        final long revision = VsDynamicLight.lightingRevision();
        WORLD_LIGHT_SHIPS.clear();
        WORLD_LIGHT_FRAME.begin(level, storage, revision);
        VSGameUtilsKt.getShipObjectWorld(
                Minecraft.getInstance()).getLoadedShips().forEach(ship -> {
            ClientShip cs = ship;
            if (!isShipRelevantToWorldFromShipFrame(cs, viewport)) return;
            WORLD_LIGHT_SHIPS.add(cs);
            WORLD_LIGHT_FRAME.add(cs, cs.getId(), cs.getShipAABB(),
                cs.getRenderTransform().getShipToWorld(), cs.getActiveChunksSet());
        });
        if (WORLD_LIGHT_FRAME.finish() && storage.canReuseUnchangedFrame()
            && revision == VsDynamicLight.lightingRevision()) return;
        storage.beginFrame();
        occluders.beginFrame();
        for (final ClientShip cs : WORLD_LIGHT_SHIPS) {
            storage.populateFromShip(level, cs, null, occluders);
        }
        storage.pruneUnused();
        storage.upload();
        occluders.upload();
        WORLD_LIGHT_FRAME.commit(storage.canReuseUnchangedFrame() && revision == VsDynamicLight.lightingRevision());
    }

    public static void populateLightSectionStorage(ClientLevel level) {
        if (level == null || !VSGameConfig.CLIENT.getDynamicShipLighting()) {
            VsDynamicLight.releaseDisabledResources();
            return;
        }
        final VsShipLightStorage storage = getLightStorage();
        storage.beginFrame();
        storage.beginSettleTick(level.getGameTime(), level.getLightEngine().hasLightWork());
        for (ClientShip clientShip : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            final AABBdc aabb = clientShip.getRenderAABB();
            if (aabb == null) {
                continue;
            }
            if (storage.shipNeedsResettle(clientShip.getId())) {
                storage.markAabbDirty(
                    aabb.minX(), aabb.minY(), aabb.minZ(),
                    aabb.maxX(), aabb.maxY(), aabb.maxZ());
            }
            storage.requestSectionsInAabb(level,
                aabb.minX(), aabb.minY(), aabb.minZ(),
                aabb.maxX(), aabb.maxY(), aabb.maxZ());
        }
        storage.pruneUnused();
        storage.upload();
    }

    public static void populateBiomeSectionStorage(ClientLevel level) {
        if (level == null || !VSGameConfig.CLIENT.getDynamicShipBiomeTinting()) {
            if (biomeStorage != null) {
                biomeStorage.delete();
                biomeStorage = null;
            }
            return;
        }
        final VsShipBiomeColorStorage biomeStorageLocal = getBiomeStorage();
        biomeStorageLocal.beginFrame();
        for (ClientShip clientShip : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            final AABBdc aabb = clientShip.getRenderAABB();
            if (aabb == null) continue;
            biomeStorageLocal.requestSectionsInAabb(level,
                aabb.minX(), aabb.minY(), aabb.minZ(),
                aabb.maxX(), aabb.maxY(), aabb.maxZ());
        }
        biomeStorageLocal.pruneUnused();
        biomeStorageLocal.upload();
    }

    private static boolean isShipRelevantToWorldFromShipFrame(ClientShip ship, Viewport viewport) {
        if (viewport == null) return true;
        final AABBdc aabb = ship.getRenderAABB();
        if (aabb == null) return false;
        return isExpandedAabbVisible(viewport, aabb, WORLD_FROM_SHIP_VISIBILITY_PADDING);
    }

    private static boolean isExpandedAabbVisible(Viewport viewport, AABBdc aabb, double padding) {
        final double minX = aabb.minX() - padding;
        final double minY = aabb.minY() - padding;
        final double minZ = aabb.minZ() - padding;
        final double maxX = aabb.maxX() + padding;
        final double maxY = aabb.maxY() + padding;
        final double maxZ = aabb.maxZ() + padding;
        final double centerX = (minX + maxX) * 0.5;
        final double centerY = (minY + maxY) * 0.5;
        final double centerZ = (minZ + maxZ) * 0.5;
        final int x = Mth.floor(centerX);
        final int y = Mth.floor(centerY);
        final int z = Mth.floor(centerZ);
        final float extentX = (float) ((maxX - minX) * 0.5 + Math.abs(centerX - x) + 1.0);
        final float extentY = (float) ((maxY - minY) * 0.5 + Math.abs(centerY - y) + 1.0);
        final float extentZ = (float) ((maxZ - minZ) * 0.5 + Math.abs(centerZ - z) + 1.0);
        return viewport.isBoxVisible(x, y, z, extentX, extentY, extentZ);
    }

    public static GlProgram<ChunkShaderInterface> getOrCreateShipProgram(ChunkShaderOptions options) {
        int features = computeFeatureBits() | (currentMaterials == null ? 0 : FEATURE_MATERIAL) | (maskMode == 0 ? 0 : FEATURE_MASK)
            | (currentPiece == null ? 0 : FEATURE_PIECE);
        ShaderCacheKey key = new ShaderCacheKey(options, features);
        GlProgram<ShipThing> program = cachedPrograms.get(key);
        if (program == null) {
            program = createShader("blocks/block_layer_opaque", options, features);
            cachedPrograms.put(key, program);
        }
        return (GlProgram<ChunkShaderInterface>) (Object) program;
    }

    /** Snapshot the VS shader-feature config bits at program-build time. */
    private static int computeFeatureBits() {
        int bits = 0;
        if (VSGameConfig.CLIENT.getDynamicShipBiomeTinting()) bits |= FEATURE_BIOME;
        if (VSGameConfig.CLIENT.getDynamicShipLighting()) bits |= FEATURE_LIGHT;
        if (VSGameConfig.CLIENT.getBetterVanillaShipShading()) bits |= FEATURE_SHADE;
        if (VSGameConfig.CLIENT.isShipToWorldShaderEnabled()) bits |= FEATURE_SHIP_ON_SHIP;
        return bits;
    }

    public static boolean shouldPackVertexColor(final boolean inShipyard) {
        final boolean customShader = inShipyard ? computeFeatureBits() != 0
            : VSGameConfig.CLIENT.isShipToWorldShaderEnabled();
        return customShader && !LoadedMods.getNvidiumEnabled()
            && !(LoadedMods.getIris() && IrisCompat.isIrisShaderActive());
    }

    public static boolean anyShipShaderFeatureEnabled() {
        return currentPiece != null || maskMode != 0 || currentMaterials != null || computeFeatureBits() != 0;
    }

    public static void setupShipShaderState(GlProgram<ChunkShaderInterface> program, ChunkRenderMatrices matrices, Matrix4fc transformMatrix) {
        ShipThing shipInterface = (ShipThing) program.getInterface();
        ShipShadowRenderer.bind(shipInterface.shadowUniforms(program.handle()));
        shipInterface.setupState();
        if (currentPiece != null) previousPlaneTexture = NativeShipPieces.bind(program.handle(), currentPiece, pieceCamera.x, pieceCamera.y, pieceCamera.z);
        if (maskMode != 0) GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "vs_MaskMode"), maskMode);
        if (currentMaterials != null) {
            if (shipInterface.materials == null) shipInterface.materials = new ShipMaterialUniforms(program.handle());
            final var uniforms = shipInterface.materials;
            previousMaterialTexture = uniforms.bindTable(currentMaterials.getTable(), ShipMaterialUniforms.TERRAIN_TEXTURE_UNIT);
            uniforms.select(currentMaterials);
            uniforms.origin((float) materialOrigin.x, (float) materialOrigin.y, (float) materialOrigin.z);
            if (maskMode == 0 && currentMaterials.getBlended()) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
            }
        }
        // Set projection and model-view matrices
        shipInterface.setProjectionMatrix(matrices.projection());
        shipInterface.setModelViewMatrix(matrices.modelView());
        // Set transform matrix (identity if not provided)
        shipInterface.setTransformMatrix(transformMatrix != null ? transformMatrix : new Matrix4f().identity());
        // Local-to-world maps the ship-local vertex space (after sodium's chunk
        // translation) into absolute world block coordinates so the shader can
        // look up world-space block/sky lighting.
        Matrix4f localToWorld = CURRENT_LOCAL_TO_WORLD.get();
        shipInterface.setLocalToWorldMatrix(localToWorld != null ? localToWorld : new Matrix4f().identity());
        int[] origin = CURRENT_RENDER_ORIGIN.get();
        if (origin != null) {
            shipInterface.setRenderOrigin(origin[0], origin[1], origin[2]);
        } else {
            shipInterface.setRenderOrigin(0, 0, 0);
        }
        shipInterface.setLightSectionsSampler(LIGHT_SECTIONS_TEXTURE_UNIT);
        shipInterface.setLightLutSampler(LIGHT_LUT_TEXTURE_UNIT);
        shipInterface.setBiomeSectionsSampler(BIOME_SECTIONS_TEXTURE_UNIT);
        shipInterface.setBiomeLutSampler(BIOME_LUT_TEXTURE_UNIT);
        final boolean lighting = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        shipInterface.setShipEmitters(SHIP_EMITTER_LIST_TEXTURE_UNIT, lighting ? getShipEmitterList().size() : 0);
        shipInterface.setShipOccluders(SHIP_OCCLUDER_LIST_TEXTURE_UNIT, lighting ? getShipOccluderList().size() : 0);
    }

    /** Stores transform for the next render() call on the current thread. */
    public static void pushTransform(Matrix4f transform) {
        CURRENT_TRANSFORM.set(transform);
    }

    /** Retrieves and clears the stored transform for this thread. */
    public static Matrix4f popTransform() {
        Matrix4f transform = CURRENT_TRANSFORM.get();
        CURRENT_TRANSFORM.remove();
        return transform;
    }

    public static void pushLocalToWorld(Matrix4f m) {
        CURRENT_LOCAL_TO_WORLD.set(m);
    }

    public static void pushRenderOrigin(int x, int y, int z) {
        CURRENT_RENDER_ORIGIN.set(new int[] { x, y, z });
    }

    public static boolean isRenderingShip() {
        return IS_RENDERING_SHIP.get();
    }

    public static void onChunkAdded(final ClientLevel level, final int x, final int z) {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) {
            ChunkTrackerHolder.get(level).onChunkStatusAdded(x, z, ChunkStatus.FLAG_HAS_BLOCK_DATA);
            markShipSectionCacheDirty(level, x, z);
            if (VSGameUtilsKt.getShipManagingPos(level, x, z) instanceof final ClientShip ship
                    && ShipBatchRenderer.meshesShip(level, ship)) {
                for (int sy = level.getMinSection(); sy < level.getMaxSection(); sy++) {
                    ShipBatchRenderer.INSTANCE.markSectionDirty(ship.getId(), x, sy, z);
                }
            }
        }
    }

    public static boolean hasWorldGeometry(final int x, final int y, final int z) {
        return worldGeometry(x, y, z) != null;
    }

    public static @Nullable Object worldGeometry(final int x, final int y, final int z) {
        return SodiumWorldRenderer.instanceNullable() instanceof SodiumWorldRendererDuck duck
            ? duck.vs$worldGeometry(x, y, z) : null;
    }

    public static boolean isSectionReadyOrOutOfView(final int x, final int y, final int z) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        return renderer != null && (renderer.isSectionReady(x, y, z)
            || (renderer instanceof SodiumWorldRendererDuck duck && !duck.vs$isShipChunkVisible(x, y, z)));
    }

    public static void onChunkRemoved(final ClientLevel level, final int x, final int z) {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.SODIUM) {
            ChunkTrackerHolder.get(level).onChunkStatusRemoved(x, z, ChunkStatus.FLAG_HAS_BLOCK_DATA);
            markShipSectionCacheDirty(level, x, z);
        }
    }

    public static boolean hasCompiledShipGeometry(final ClientShip ship) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (!(renderer instanceof final SodiumWorldRendererDuck duck)) {
            return false;
        }
        final SortedRenderLists list = duck.vs$getShipRenderList(ship);
        if (list == null) {
            return false;
        }
        for (final TerrainRenderPass pass : DefaultTerrainRenderPasses.ALL) {
            if (hasRenderableGeometryForPass(list, pass)) {
                return true;
            }
        }
        return false;
    }

    public static void markShipRenderListsDirty() {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer instanceof SodiumWorldRendererDuck duck) {
            duck.vs$markShipRenderListsDirty();
        }
    }

    public static void markShipSectionCacheDirty(final ClientShip ship) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer instanceof SodiumWorldRendererDuck duck) {
            duck.vs$invalidateShipSectionCache(ship);
        }
    }

    public static void markShipSectionCacheDirty(final ClientLevel level, final int x, final int z) {
        if (VSGameUtilsKt.getShipManagingPos(level, x, z) instanceof ClientShip ship) {
            markShipSectionCacheDirty(ship);
        } else {
            markShipRenderListsDirty();
        }
    }

    public static void vsRenderLayer(RenderSectionManager renderSectionManager, ChunkRenderMatrices matrices, TerrainRenderPass pass, double x, double y, double z,
            CommandList commandList) {

        VSGameEvents.INSTANCE.getShipsStartRenderingSodium().emit(new VSGameEvents.ShipStartRenderEventSodium(
            pass, matrices, x, y, z
        ));
        final boolean dynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        final boolean dynamicBiome = VSGameConfig.CLIENT.getDynamicShipBiomeTinting();
        final VsShipLightStorage storage = dynamicLight ? getLightStorage() : null;
        final VsShipBiomeColorStorage biomeStorageLocal = dynamicBiome ? getBiomeStorage() : null;
        final var lists = ((RenderSectionManagerDuck) renderSectionManager).vs_getShipRenderLists();
        final boolean materialsEnabled = ShipRenderViews.getMaterialTable() != null
            && !ShipRenderConfig.shaderPackActive();
        final var renderableShips = new ArrayList<ClientShip>();
        boolean sort = false;
        for (final var entry : lists.entrySet()) {
            final var ship = entry.getKey();
            if (!ShipRenderViews.shouldRenderShip(ship)) continue;
            if (ShipBatchRenderer.INSTANCE.drawsFarTerrainShip(ship.getId())) continue;
            final var stack = materialsEnabled ? ShipRenderViews.materialsFor(ship) : null;
            if (stack != null && stack.getBlended()) {
                if (pass != DefaultTerrainRenderPasses.TRANSLUCENT) continue;
                sort = true;
            } else if (!hasRenderableGeometryForPass(entry.getValue(), pass)) continue;
            renderableShips.add(ship);
        }
        if (sort) renderableShips.sort((a, b) -> Double.compare(
            b.getRenderTransform().getPosition().distanceSquared(x, y, z),
            a.getRenderTransform().getPosition().distanceSquared(x, y, z)));
        for (final var ship : renderableShips) {
            final var list = lists.get(ship);
            final var stack = materialsEnabled ? ShipRenderViews.materialsFor(ship) : null;
            if (stack != null && stack.getBlended()) {
                for (final var source : DefaultTerrainRenderPasses.ALL) {
                    if (source == pass || !hasRenderableGeometryForPass(list, source)) continue;
                    drawShipPass(renderSectionManager, matrices, source, x, y, z, commandList, ship, list, stack, storage, biomeStorageLocal);
                }
                if (!hasRenderableGeometryForPass(list, pass)) continue;
            }
            drawShipPass(renderSectionManager, matrices, pass, x, y, z, commandList, ship, list, stack, storage, biomeStorageLocal);
        }
    }

    private static void drawShipPass(RenderSectionManager renderSectionManager, ChunkRenderMatrices matrices,
        TerrainRenderPass pass, double x, double y, double z, CommandList commandList, ClientShip ship,
        SortedRenderLists renderList, ShipMaterialStack materials, VsShipLightStorage storage,
        VsShipBiomeColorStorage biomeStorageLocal) {
        var pieces = NativeShipPieces.pieces(Minecraft.getInstance().level, ship.getId());
        for (int i = 0; i < Math.max(1, pieces.size()); i++) {
            var piece = pieces.isEmpty() ? null : ShipPieceRenderFrames.rendered(pieces.get(i));
            if (piece != null && !ShipRenderViews.isWithinShipRenderDistance(piece.getWorldBounds(), x, y, z)) continue;
            drawShipImage(renderSectionManager, matrices, pass, x, y, z, commandList, ship, renderList, materials,
                storage, biomeStorageLocal, piece);
        }
    }

    private static final float[] CACHED_SHIP_FOG = new float[2];
    private static boolean shipFogValid;
    private static float shipFogInputStart = Float.NaN;
    private static float shipFogInputEnd = Float.NaN;

    private static void drawShipImage(RenderSectionManager renderSectionManager, ChunkRenderMatrices matrices,
        TerrainRenderPass pass, double x, double y, double z, CommandList commandList, ClientShip ship,
        SortedRenderLists renderList, ShipMaterialStack materials, VsShipLightStorage storage,
        VsShipBiomeColorStorage biomeStorageLocal, ShipPhysicalPiece piece) {
        if (maskMode == 0) VSGameEvents.INSTANCE.getRenderShipSodium().emit(new ShipRenderEventSodium(pass, matrices, x, y, z, ship, renderList));
        final ShipTransform shipTransform = ship.getRenderTransform();

        final float distanceScaling = 1 / (float) shipTransform.getShipToWorldScaling().x();
        final float initialFogStart = RenderSystem.getShaderFogStart();
        final float initialFogEnd = RenderSystem.getShaderFogEnd();
        if (!shipFogValid || initialFogStart != shipFogInputStart || initialFogEnd != shipFogInputEnd) {
            shipFogInputStart = initialFogStart;
            shipFogInputEnd = initialFogEnd;
            CACHED_SHIP_FOG[0] = initialFogStart;
            CACHED_SHIP_FOG[1] = initialFogEnd;
            LodCompat.adjustShipFog(CACHED_SHIP_FOG);
            shipFogValid = true;
        }
        final float targetFogStart = CACHED_SHIP_FOG[0] * distanceScaling;
        final float targetFogEnd = CACHED_SHIP_FOG[1] * distanceScaling;
        final boolean fogAdjusted = targetFogStart != initialFogStart || targetFogEnd != initialFogEnd;

        if (fogAdjusted) {
            RenderSystem.setShaderFogStart(targetFogStart);
            RenderSystem.setShaderFogEnd(targetFogEnd);
        }

        final Vector3dc cameraShipSpace = (piece == null ? shipTransform.getWorldToShip() : piece.getWorldToShip()).transformPosition(new Vector3d(x, y, z));
        final Matrix4dc s = piece == null ? shipTransform.getShipToWorld() : piece.getShipToWorld();
        final Matrix4d newModelView = new Matrix4d(matrices.modelView())
            .translate(-x, -y, -z)
            .mul(s)
            .translate(cameraShipSpace);

        // Build a precision-friendly matrix that maps a sodium-chunk-local vertex
        // pos to (worldPos - renderOrigin), where renderOrigin is the integer
        // camera world block position. Combined with the ivec3 renderOrigin
        // uniform, the shader can reconstruct an exact world block pos for the
        // flywheel-style light fetch.
        //
        // We want `M * p = worldPos - origin = S*(p + cameraShipSpace) - origin`.
        // To stay precision-friendly when origin can be ~30M, we build:
        //   T(camera-origin) * T(-camera) * S * T(cameraShipSpace)
        // = T(-origin) * S * T(cameraShipSpace)
        // where the FINAL translation column equals (cameraWorld - origin) ~= frac
        // and is therefore safe to truncate to float.
        final int originX = (int) Math.floor(x);
        final int originY = (int) Math.floor(y);
        final int originZ = (int) Math.floor(z);
        final Matrix4d localToCameraRel = new Matrix4d()
            .translate(x - originX, y - originY, z - originZ)
            .translate(-x, -y, -z)
            .mul(s)
            .translate(cameraShipSpace);

        final ChunkRenderMatrices newMatrices =
            new ChunkRenderMatrices(matrices.projection(), new Matrix4f(newModelView));
        DefaultChunkRenderer chunkRenderer = (DefaultChunkRenderer) ((RenderSectionManagerAccessor) renderSectionManager).getChunkRenderer();

        // Stash uniforms for the mixin's redirected begin() to consume
        pushTransform(new Matrix4f(s));
        pushLocalToWorld(new Matrix4f(localToCameraRel));
        pushRenderOrigin(originX, originY, originZ);
        IS_RENDERING_SHIP.set(true);

        // Bind the world-light + biome-color buffer textures so the ship
        // shader can sample them. Bound only when the corresponding feature
        // is enabled; the shaders' #ifdef gates ensure the matching sampler
        // is never read when its feature is off.
        if (storage != null) storage.bind(LIGHT_SECTIONS_TEXTURE_UNIT, LIGHT_LUT_TEXTURE_UNIT);
        if (biomeStorageLocal != null) biomeStorageLocal.bind(BIOME_SECTIONS_TEXTURE_UNIT, BIOME_LUT_TEXTURE_UNIT);
        // Same world-from-ship storage the world chunk shader queries —
        // bound here so the ship shader can read it for ship-on-ship.
        if (VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) {
            getShipEmitterList().bind(SHIP_EMITTER_LIST_TEXTURE_UNIT);
        }

        final boolean blended = maskMode == 0 && materials != null && materials.getBlended();
        final boolean depthWrite = blended && GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        currentPiece = piece;
        if (piece != null) pieceCamera.set(x, y, z);
        currentMaterials = materials;
        if (materials != null) materialOrigin.set(cameraShipSpace).sub(
            ship.getChunkClaim().getXStart() << 4, 0, ship.getChunkClaim().getZStart() << 4);
        try {
            chunkRenderer.render(newMatrices, commandList, renderList, pass,
                new CameraTransform(cameraShipSpace.x(), cameraShipSpace.y(), cameraShipSpace.z()));
        } finally {
            currentPiece = null;
            NativeShipPieces.restore(previousPlaneTexture);
            previousPlaneTexture = -1;
            ShipMaterialUniforms.restoreTable(previousMaterialTexture, ShipMaterialUniforms.TERRAIN_TEXTURE_UNIT);
            previousMaterialTexture = -1;
            currentMaterials = null;
            IS_RENDERING_SHIP.set(false);
            if (blended) RenderSystem.depthMask(depthWrite);
            if (fogAdjusted) {
                RenderSystem.setShaderFogStart(initialFogStart);
                RenderSystem.setShaderFogEnd(initialFogEnd);
            }
        }

        if (maskMode == 0) VSGameEvents.INSTANCE.getPostRenderShipSodium().emit(new ShipRenderEventSodium(pass, matrices, x, y, z, ship, renderList));
    }

    private static boolean hasRenderableGeometryForPass(final SortedRenderLists renderList, final TerrainRenderPass pass) {
        final Iterator<ChunkRenderList> iterator = renderList.iterator(pass.isReverseOrder());
        while (iterator.hasNext()) {
            final ChunkRenderList chunkRenderList = iterator.next();
            if (pass == DefaultTerrainRenderPasses.SOLID && chunkRenderList.getSectionsWithEntitiesCount() > 0) {
                return true;
            }
            if (chunkRenderList.getSectionsWithGeometryCount() <= 0) {
                continue;
            }

            final SectionRenderDataStorage storage = chunkRenderList.getRegion().getStorage(pass);
            if (storage == null) {
                continue;
            }

            final ByteIterator sections = chunkRenderList.sectionsWithGeometryIterator(pass.isReverseOrder());
            if (sections == null) {
                continue;
            }

            while (sections.hasNext()) {
                final int sectionIndex = sections.nextByteAsInt();
                if (SectionRenderDataUnsafe.getSliceMask(storage.getDataPointer(sectionIndex)) != 0) {
                    return true;
                }
            }
        }
        return false;
    }


    public static void renderShips(RenderSectionManager renderSectionManager, RenderType renderLayer, ChunkRenderMatrices matrices, double x, double y, double z) {
        if (renderLayer == RenderType.solid()) {
            renderShipsForPass(renderSectionManager, matrices, DefaultTerrainRenderPasses.SOLID, x, y, z);
            renderShipsForPass(renderSectionManager, matrices, DefaultTerrainRenderPasses.CUTOUT, x, y, z);
        } else if (renderLayer == RenderType.translucent()) {
            renderShipsForPass(renderSectionManager, matrices, DefaultTerrainRenderPasses.TRANSLUCENT, x, y, z);
        }
        renderBatchedShips(renderLayer, matrices, x, y, z);
        if (renderLayer == RenderType.solid() && ShipRenderViews.hasOverlayListeners()
            && !ShipRenderConfig.shaderPackActive()) {
            final PoseStack pose = new PoseStack();
            pose.last().pose().set(matrices.modelView());
            ShipRenderViews.recordNativeTerrain(pose, new Matrix4f(matrices.projection()), x, y, z,
                (target, ship, terrain) -> geometryMask(renderSectionManager, target, ship, terrain));
        }
    }

    private static ShipGeometryMask geometryMask(final RenderSectionManager manager, final ShipMaskTarget target,
        final ClientShip ship, final ShipMaskTerrain terrain) {
        shipFogValid = false;
        final var list = ((RenderSectionManagerDuck) manager).vs_getShipRenderLists().get(ship);
        if (list == null) return null;
        final var matrices = new ChunkRenderMatrices(terrain.getProjection(), terrain.getModelView());
        final var materials = ShipRenderViews.materialsFor(ship);
        return target.render(terrain, ship.getRenderAABB(), () -> {
            try (var bindings = new ShipMaskBindings(true, true)) {
                final int atlas = RenderSystem.getShaderTexture(0);
                final int lightmap = RenderSystem.getShaderTexture(2);
                final var minecraft = Minecraft.getInstance();
                RenderDevice.enterManagedCode();
                try (var commands = RenderDevice.INSTANCE.createCommandList()) {
                    RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
                    RenderSystem.setShaderTexture(2, ((LightTextureAccessor) minecraft.gameRenderer.lightTexture()).vs$getLightTexture().getId());
                    for (final var pass : DefaultTerrainRenderPasses.ALL) {
                        if (!hasRenderableGeometryForPass(list, pass)) continue;
                        maskMode = pass == DefaultTerrainRenderPasses.TRANSLUCENT || (materials != null && materials.getBlended()) ? 2 : 1;
                        drawShipPass(manager, matrices, pass, terrain.getX(), terrain.getY(), terrain.getZ(), commands,
                            ship, list, materials, VSGameConfig.CLIENT.getDynamicShipLighting() ? getLightStorage() : null,
                            VSGameConfig.CLIENT.getDynamicShipBiomeTinting() ? getBiomeStorage() : null);
                    }
                } finally {
                    maskMode = 0;
                    RenderSystem.setShaderTexture(0, atlas);
                    RenderSystem.setShaderTexture(2, lightmap);
                    RenderDevice.exitManagedCode();
                }
            }
        });
    }

    private static final PoseStack BATCHED_POSE_STACK = new PoseStack();
    private static final Matrix4f BATCHED_PROJECTION = new Matrix4f();

    public static void renderBatchedShips(RenderType renderLayer, ChunkRenderMatrices matrices,
            double x, double y, double z) {
        if (ShipRenderConfig.shaderPackActive() && IrisCompat.isRenderingShadowPass()) {
            return;
        }
        if (renderLayer == RenderType.solid()) {
            syncBatchedAnimatedSpriteIndex();
            final var view = ShipRenderViews.getCurrent();
            ShipBatchRenderer.INSTANCE.beginFrame(view == null ? Minecraft.getInstance().level : view.getLevel());
            final boolean hasShips = ShipBatchRenderer.INSTANCE.hasRenderableShips();
            if (!hasShips && !ShipBatchRenderer.INSTANCE.hasPendingDistantMeshes()) {
                return;
            }
            BATCHED_POSE_STACK.last().pose().set(matrices.modelView());
            BATCHED_PROJECTION.set(matrices.projection());
            final Frustum frustum = view != null
                ? view.getFrustum()
                : ShipRenderFrustum.create(BATCHED_POSE_STACK.last().pose(), BATCHED_PROJECTION, x, y, z);
            if (!hasShips) {
                ShipBatchRenderer.INSTANCE.buildPendingDistantMeshes(x, y, z, frustum);
                return;
            }
            drawBatchedLayers(false, BATCHED_POSE_STACK, x, y, z, BATCHED_PROJECTION, frustum);
            ShipBatchRenderer.INSTANCE.markVisibleAnimatedSprites(SpriteUtil::markSpriteActive);
        } else if (renderLayer == RenderType.translucent()) {
            if (!ShipBatchRenderer.INSTANCE.hasRenderableShips()) {
                return;
            }
            BATCHED_POSE_STACK.last().pose().set(matrices.modelView());
            BATCHED_PROJECTION.set(matrices.projection());
            final var view = ShipRenderViews.getCurrent();
            final Frustum frustum = view != null
                ? view.getFrustum()
                : ShipRenderFrustum.create(BATCHED_POSE_STACK.last().pose(), BATCHED_PROJECTION, x, y, z);
            // Sorted layers (translucent, tripwire) draw after the terrain they blend over.
            drawBatchedLayers(true, BATCHED_POSE_STACK, x, y, z, BATCHED_PROJECTION, frustum);
        }
    }

    private static void drawBatchedLayers(final boolean sorted, final PoseStack poseStack, final double x,
        final double y, final double z, final Matrix4f projection, final Frustum frustum) {
        for (int i = 0; i < ShipSectionMesh.CHUNK_LAYERS.length; i++) {
            if (ShipSectionMesh.isSorted(i) == sorted) {
                ShipBatchRenderer.INSTANCE.drawLayer(ShipSectionMesh.CHUNK_LAYERS[i], poseStack, x, y, z,
                    projection, frustum);
            }
        }
    }

    private static Object cachedBlockAtlasTextures = null;

    private static void syncBatchedAnimatedSpriteIndex() {
        final TextureAtlas atlas = Minecraft.getInstance().getModelManager()
            .getAtlas(TextureAtlas.LOCATION_BLOCKS);
        if (atlas == null) {
            return;
        }
        final var texturesByName = ((TextureAtlasAccessor) atlas).vs$getTexturesByName();
        if (texturesByName == cachedBlockAtlasTextures) {
            return;
        }
        cachedBlockAtlasTextures = texturesByName;
        final List<TextureAtlasSprite> animated = new ArrayList<>();
        for (final TextureAtlasSprite sprite : texturesByName.values()) {
            if (SpriteUtil.hasAnimation(sprite)) {
                animated.add(sprite);
            }
        }
        ShipBatchRenderer.INSTANCE.setAnimatedSpriteIndex(texturesByName, animated);
    }

    private static void renderShipsForPass(RenderSectionManager renderSectionManager, ChunkRenderMatrices matrices,
            TerrainRenderPass pass, double x, double y, double z) {
        shipFogValid = false;
        CommandList commandList = RenderDevice.INSTANCE.createCommandList();
        try {
            vsRenderLayer(renderSectionManager, matrices, pass, x, y, z, commandList);
        } finally {
            commandList.close();
            IS_RENDERING_SHIP.set(false);
        }
    }

    public static GlProgram<ChunkShaderInterface> getOrCreateWorldProgram(ChunkShaderOptions options) {
        GlProgram<WorldThing> program = cachedWorldPrograms.get(options);
        if (program == null) {
            program = createWorldShader("blocks/world/block_layer_opaque", options);
            cachedWorldPrograms.put(options, program);
        }
        return (GlProgram<ChunkShaderInterface>) (Object) program;
    }

    public static void setupWorldShaderState(GlProgram<ChunkShaderInterface> program, ChunkRenderMatrices matrices) {
        WorldThing wt = (WorldThing) program.getInterface();
        ShipShadowRenderer.bind(wt.shadowUniforms(program.handle()));
        wt.setupState();
        wt.setProjectionMatrix(matrices.projection());
        wt.setModelViewMatrix(matrices.modelView());

        // Sodium hands the VSH `position = vertex - cameraExact`. We want
        // `vertex - floor(camera)` so that floor() at the fragment is stable
        // as the camera's fractional drifts through an integer boundary. The
        // VSH adds u_VsCameraFrac to convert; the FSH then does
        //   block = floor(v_CameraRelWorldPos) + u_VsRenderOrigin
        // = floor(vertex - floor(camera)) + floor(camera) = floor(vertex).
        Vec3 cameraPos = ShipRenderViews.getCameraPosition();
        int ox = (int) Math.floor(cameraPos.x);
        int oy = (int) Math.floor(cameraPos.y);
        int oz = (int) Math.floor(cameraPos.z);
        wt.setRenderOrigin(ox, oy, oz);
        wt.setCameraFrac(
                (float) (cameraPos.x - ox),
                (float) (cameraPos.y - oy),
                (float) (cameraPos.z - oz));
        final boolean lighting = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        wt.setShipEmitters(SHIP_EMITTER_LIST_TEXTURE_UNIT, lighting ? getShipEmitterList().size() : 0);
        wt.setShipOccluders(SHIP_OCCLUDER_LIST_TEXTURE_UNIT, lighting ? getShipOccluderList().size() : 0);
    }

    private static GlProgram.Builder chunkProgram(String name, GlShader vertex, GlShader fragment, ShaderConstants constants) {
        final var builder = GlProgram.builder(new ResourceLocation("valkyrienskies", name))
            .attachShader(vertex)
            .attachShader(fragment)
            .bindFragmentData("fragColor", ChunkShaderBindingPoints.FRAG_COLOR);
        if (constants.getDefineStrings().stream().anyMatch(define -> define.startsWith("#define VERT_TEX_SCALE "))) {
            try {
                final Class<?> attributes = ChunkShaderBindingPoints.class;
                return builder.bindAttribute("a_PosId", attributes.getField("ATTRIBUTE_POSITION_ID").getInt(null))
                    .bindAttribute("a_Color", attributes.getField("ATTRIBUTE_COLOR").getInt(null))
                    .bindAttribute("a_TexCoord", attributes.getField("ATTRIBUTE_BLOCK_TEXTURE").getInt(null))
                    .bindAttribute("a_LightCoord", attributes.getField("ATTRIBUTE_LIGHT_TEXTURE").getInt(null));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing compact chunk vertex attributes", e);
            }
        }
        return builder.bindAttribute("a_Position", ChunkShaderBindingPoints.ATTRIBUTE_POSITION)
            .bindAttribute("a_Color", ChunkShaderBindingPoints.ATTRIBUTE_COLOR)
            .bindAttribute("a_TexCoord", ChunkShaderBindingPoints.ATTRIBUTE_TEXTURE)
            .bindAttribute("a_LightAndData", ChunkShaderBindingPoints.ATTRIBUTE_LIGHT_MATERIAL_INDEX);
    }

    private static GlProgram<WorldThing> createWorldShader(String path, ChunkShaderOptions options) {
        ShaderConstants constants = createWorldShaderConstants(options);

        GlShader vertShader = ShaderLoader.loadShader(ShaderType.VERTEX,
                new ResourceLocation("valkyrienskies", path + ".vsh"), constants);
        GlShader fragShader = ShaderLoader.loadShader(ShaderType.FRAGMENT,
                new ResourceLocation("valkyrienskies", path + ".fsh"), constants);

        try {
            return chunkProgram("world_chunk_shader", vertShader, fragShader, constants)
                    .link((shader) -> new WorldThing(shader, options));
        } finally {
            vertShader.delete();
            fragShader.delete();
        }
    }

    private static ShaderConstants createWorldShaderConstants(ChunkShaderOptions options) {
        // Sodium's stock chunk shader uses USE_FRAGMENT_DISCARD / USE_FOG /
        // USE_VANILLA_COLOR_FORMAT defines from the pass options. We want the
        // same set so the world shader handles cutout / translucent passes
        // correctly. USE_VANILLA_COLOR_FORMAT is dropped — our shader doesn't
        // implement that compatibility branch.
        ShaderConstants.Builder builder = ShaderConstants.builder();
        for (String define : options.constants().getDefineStrings()) {
            String[] parts = define.split("\\s+", 3);
            if (parts.length < 2 || !"#define".equals(parts[0])) continue;
            String name = parts[1];
            if ("USE_VANILLA_COLOR_FORMAT".equals(name)) continue;
            if (parts.length == 2) builder.add(name);
            else builder.add(name, parts[2]);
        }
        return builder.build();
    }

    /**
     * True when ship-to-world dynamic lighting should override sodium's stock
     * chunk shader. Gated only on the config because the mesher mixin packs
     * face-slot bits into the alpha byte for world chunks whenever the config
     * is on; sodium's stock shader would misinterpret those bits as plain AO,
     * so the swap MUST stay aligned with the packing — no "skip when no ships
     * are nearby" optimization. The world shader runs fine with empty storage
     * (LUT lookups return 0, emitter loop runs 0 times, no visible effect).
     */
    public static boolean shouldUseWorldFromShipShader() {
        return !LoadedMods.getNvidiumEnabled() && VSGameConfig.CLIENT.isShipToWorldShaderEnabled();
    }

    private static GlProgram<ShipThing> createShader(String path, ChunkShaderOptions options, int features) {
        ShaderConstants constants = createShipShaderConstants(options, features);

        GlShader vertShader = ShaderLoader.loadShader(ShaderType.VERTEX,
                new ResourceLocation("valkyrienskies", path + ".vsh"), constants);
        
        final ResourceLocation fragment = new ResourceLocation("valkyrienskies", path + ".fsh");
        GlShader fragShader = null;
        try {
            if ((features & FEATURE_MATERIAL) != 0) {
                final String source = ShipMaterials.terrainFragment(Minecraft.getInstance().getResourceManager(),
                    ShaderLoader.getShaderSource(fragment));
                fragShader = new GlShader(ShaderType.FRAGMENT, fragment, ShaderParser.parseShader(source, constants));
            } else {
                fragShader = ShaderLoader.loadShader(ShaderType.FRAGMENT, fragment, constants);
            }
            return chunkProgram("chunk_shader", vertShader, fragShader, constants)
                    .link((shader) -> new ShipThing(shader, options, features));
        } finally {
            vertShader.delete();
            if (fragShader != null) fragShader.delete();
        }
    }

    private static ShaderConstants createShipShaderConstants(ChunkShaderOptions options, int features) {
        ShaderConstants.Builder builder = ShaderConstants.builder();

        final boolean nativeColor = (features & ~(FEATURE_MATERIAL | FEATURE_MASK | FEATURE_PIECE)) == 0;
        for (String define : options.constants().getDefineStrings()) {
            String[] parts = define.split("\\s+", 3);
            if (parts.length < 2 || !"#define".equals(parts[0])) {
                throw new IllegalArgumentException("Unexpected shader define format: " + define);
            }

            String name = parts[1];
            if (!nativeColor && "USE_VANILLA_COLOR_FORMAT".equals(name)) {
                continue;
            }

            if (parts.length == 2) {
                builder.add(name);
            } else {
                builder.add(name, parts[2]);
            }
        }

        // VS-specific feature defines, gated by config. Compile-time `#ifdef`
        // in the VSH/FSH means disabled features cost nothing on the GPU.
        if ((features & FEATURE_BIOME) != 0) builder.add("VS_DYNAMIC_BIOME");
        if ((features & FEATURE_LIGHT) != 0) builder.add("VS_DYNAMIC_LIGHT");
        if ((features & FEATURE_SHADE) != 0) builder.add("VS_DYNAMIC_SHADE");
        if ((features & FEATURE_SHIP_ON_SHIP) != 0) builder.add("VS_SHIP_ON_SHIP");

        if ((features & FEATURE_PIECE) != 0) builder.add("VS_NATIVE_PIECE");
        if ((features & FEATURE_MASK) != 0) builder.add("VS_TERRAIN_MASK");
        if (nativeColor) builder.add("VS_NATIVE_SHIP_COLOR");
        if ((features & FEATURE_MATERIAL) != 0) builder.add("VS_MATERIAL_TERRAIN");
        return builder.build();
    }
}
