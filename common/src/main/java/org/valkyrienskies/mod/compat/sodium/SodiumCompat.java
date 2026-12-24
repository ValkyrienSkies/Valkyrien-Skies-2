package org.valkyrienskies.mod.compat.sodium;

import org.valkyrienskies.mod.compat.sodium.shader.VsProgramBuild;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import java.util.function.Function;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.gl.shader.GlProgram;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderConstants;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderParser;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.SodiumWorldRendererDuck;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import me.jellysquid.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import me.jellysquid.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import me.jellysquid.mods.sodium.client.render.chunk.map.ChunkStatus;
import me.jellysquid.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderBindingPoints;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkFogMode;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import me.jellysquid.mods.sodium.client.render.viewport.CameraTransform;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import me.jellysquid.mods.sodium.client.render.texture.SpriteUtil;
import me.jellysquid.mods.sodium.client.util.iterator.ByteIterator;
import net.minecraft.client.Minecraft;
import org.valkyrienskies.mod.mixin.accessors.client.render.LightTextureAccessor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.nio.IntBuffer;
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
import org.lwjgl.system.MemoryStack;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.common.config.ShipAoLodTransition;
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
import org.valkyrienskies.mod.common.render.ShipImage;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.mixin.mod_compat.sodium.ShaderChunkRendererAccessor;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.hooks.VSGameEvents.ShipRenderEventSodium;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.LoadedMods.FlywheelVersion;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.flywheel.FlywheelDynLightCompat;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingState;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.sodium.shader.VsShaderSource;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipBiomeColorStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipEmitterList;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipOccluderList;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipLightStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsWorldFromShipLightStorage;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixin.accessors.client.renderer.texture.TextureAtlasAccessor;
import org.valkyrienskies.mod.mixin.mod_compat.sodium.RenderSectionManagerAccessor;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium.RenderSectionManagerDuck;
import org.valkyrienskies.mod.mixin.mod_compat.sodium.GLRenderDeviceAccessor;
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
    // Clear of the lighting features' bits below, which these used to share: 16 was FEATURE_FLOOD_GRID too, so with the
    // flood on every ship was taken for one with materials.
    private static final int FEATURE_MATERIAL = 1 << 16;
    private static final int FEATURE_MASK = 1 << 17;
    private static final int FEATURE_PIECE = 1 << 18;
    /** Many ships in one draw, their transforms in a buffer; see {@link ShipIndirectDraw}. */
    static final int FEATURE_INDIRECT = 1 << 19;
    /** With FEATURE_INDIRECT: the draws are of sides no other ship is in front of, so the program has no ship AO. */
    static final int FEATURE_NO_SHIP_AO = 1 << 20;
    /** The shadow map, where the flood does not carry sky light. */
    private static final int FEATURE_SHADOW_MAP = 1 << 21;
    /** The program getOrCreateShipProgram is asked for: 0, or the two features above. */
    private static int togetherFeatures;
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

    /** The piece of a split ship being drawn, or null. */
    public static ShipPhysicalPiece currentPiece() {
        return currentPiece;
    }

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
    /** Gate the emitter falloff by the compute-flooded light grid, so hulls and terrain block it. */
    static final int FEATURE_FLOOD_GRID = 16;
    /** Diagnostic paint that visualises the flood gate instead of shading terrain (mode in these two bits). */
    static final int FEATURE_DEBUG_FLOOD_1 = 32;
    static final int FEATURE_DEBUG_FLOOD_2 = 64;
    /** debugFloodPaint 3: paint SHIP chunks with where their own block light comes from. */
    static final int FEATURE_DEBUG_SHIP_LIGHT = 128;
    /** Ship AO merging off: VS_NO_AO_MERGE drops the AO crowd fallback; see VSGameConfig.shipAoMerging. */
    static final int FEATURE_NO_AO_MERGE = 256;
    /** Ship AO merging FAST: VS_AO_MERGE_FAST traces the AO crowd fallback in one pass; see VSGameConfig.shipAoMerging. */
    static final int FEATURE_AO_MERGE_FAST = 512;
    /** Ship AO's distance tiers dithered: VS_AO_LOD_DITHER; see VSGameConfig.shipAoLodTransition. */
    static final int FEATURE_AO_LOD_DITHER = 1024;
    /** The ship AO bits; they change the shader but are not a reason to swap in the VS ship shader. */
    static final int FEATURE_AO_BITS = FEATURE_NO_AO_MERGE | FEATURE_AO_MERGE_FAST | FEATURE_AO_LOD_DITHER;

    /** The feature bits for VSGameConfig.shipAoMerging and shipAoLodTransition. */
    static int aoFeatures() {
        final int merge = switch (VSGameConfig.CLIENT.getShipAoMerging()) {
            case EXACT -> 0;
            case FAST -> FEATURE_AO_MERGE_FAST;
            case OFF -> FEATURE_NO_AO_MERGE;
        };
        // No shader pack, so no temporal anti-aliasing to blend a dither: AUTO crossfades.
        return merge | (VSGameConfig.CLIENT.getShipAoLodTransition() == ShipAoLodTransition.DITHER
            ? FEATURE_AO_LOD_DITHER : 0);
    }

    static Map<ShaderCacheKey, GlProgram<ShipThing>> cachedPrograms = new HashMap<>();
    private static final ThreadLocal<Matrix4f> CURRENT_TRANSFORM = new ThreadLocal<>();
    private static final ThreadLocal<Matrix4f> CURRENT_LOCAL_TO_WORLD = new ThreadLocal<>();
    private static final ThreadLocal<int[]> CURRENT_RENDER_ORIGIN = new ThreadLocal<>();
    /** Per-frame occluder-list index of the ship currently being drawn; -1 when drawing anything else. */
    private static final ThreadLocal<Integer> CURRENT_SELF_SHIP_INDEX = ThreadLocal.withInitial(() -> -1);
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
    public static final int SHIP_OCCLUDER_LIST_TEXTURE_UNIT = 13;

    private static final double WORLD_FROM_SHIP_VISIBILITY_PADDING = 32.0;

    /** Cached VS world chunk programs, keyed by sodium's render-pass options. */
    private static final Map<ShaderCacheKey, GlProgram<WorldThing>> cachedWorldPrograms = new HashMap<>();
    /** Programs the driver is building; see {@link #startPrograms}. */
    private static final Map<ShaderCacheKey, VsProgramBuild> shipBuilds = new HashMap<>(), worldBuilds = new HashMap<>();

    // The storages themselves know nothing about Sodium, so they live in VsDynamicLight and are shared
    // with the 0.9 compat layer; only the frustum test below is generation-specific.

    public static VsShipLightStorage getLightStorage() {
        return VsDynamicLight.getLightStorage();
    }

    public static VsShipBiomeColorStorage getBiomeStorage() {
        return VsDynamicLight.getBiomeStorage();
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
        // The programs stay: they take the driver seconds to build, and their keys say all they depend on. Except those with
        // materials, whose shaders come from resource packs.
        cachedPrograms.entrySet().removeIf(entry -> {
            if ((entry.getKey().vsFeatureBits() & FEATURE_MATERIAL) == 0) return false;
            entry.getValue().delete();
            return true;
        });
        ShipIndirectDraw.delete();
        cachedBlockAtlasTextures = null;
        NEAREST_FIRST.clear();
        nearestFrame = -1L;
        VsDynamicLight.deleteStorages();
    }

    public static void populateWorldFromShipsForFrame(final ClientLevel level) {
        populateWorldFromShipsForFrame(level, null);
    }

    public static void populateWorldFromShipsForFrame(final ClientLevel level, final Viewport viewport) {
        VsDynamicLight.populateWorldFromShipsForFrame(level,
            viewport == null ? null : box -> isExpandedAabbVisible(viewport, box, WORLD_FROM_SHIP_VISIBILITY_PADDING));
    }

    public static void populateLightSectionStorage(final ClientLevel level) {
        VsDynamicLight.populateLightSectionStorage(level);
    }

    public static void populateBiomeSectionStorage(final ClientLevel level) {
        VsDynamicLight.populateBiomeSectionStorage(level);
    }

    public static void dispatchGpuLightFlood() {
        VsDynamicLight.dispatchGpuLightFlood();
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
            | (currentPiece == null ? 0 : FEATURE_PIECE) | togetherFeatures;
        if (VSGameConfig.CLIENT.getDebugFloodPaint() >= 3) {
            features |= FEATURE_DEBUG_SHIP_LIGHT;
        }
        final ShaderCacheKey key = new ShaderCacheKey(programOptions(options), features);
        GlProgram<ShipThing> program = cachedPrograms.get(key);
        if (program == null) {
            program = finishShipProgram(key);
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
        bits |= aoFeatures();
        if (VSGameConfig.CLIENT.isShipToWorldShaderEnabled()) {
            bits |= FEATURE_SHIP_ON_SHIP;
            if (ShipShadowRenderer.isInUse()) bits |= FEATURE_SHADOW_MAP;
            // The flood grid only ever gates ship-on-ship light, so it rides along with that bit.
            if (VSGameConfig.CLIENT.isShipToWorldLightingEnabled() && VsDynamicLight.isGpuFloodActive()) {
                bits |= FEATURE_FLOOD_GRID;
            }
        }
        return bits;
    }

    public static boolean anyShipShaderFeatureEnabled() {
        return currentPiece != null || maskMode != 0 || currentMaterials != null
            || (computeFeatureBits() & ~FEATURE_AO_BITS) != 0;
    }

    /**
     * The ship program's uniforms for one ship's draw.
     *
     * @param programBound whether the program was just bound for this pass: the shadow map's uniforms and textures
     *     are the same for every ship of a pass, so they are set then, not per ship (that takes a dozen uniform
     *     lookups and texture binds, times the ships)
     */
    public static void setupShipShaderState(GlProgram<ChunkShaderInterface> program, ChunkRenderMatrices matrices, Matrix4fc transformMatrix,
            boolean programBound) {
        ShipThing shipInterface = (ShipThing) program.getInterface();
        if (programBound) ShipShadowRenderer.bind(shipInterface.shadowUniforms(program.handle()));
        // setupState binds whatever slot 2 holds as the lightmap. By now the pass's own setup has put the world
        // lightmap there, so this is the one place a full-bright portrait can swap in its own.
        if (portraitLightmap >= 0) RenderSystem.setShaderTexture(2, portraitLightmap);
        // Textures and fog. The textures are the pass's, and the fog too unless a ship's scale changes it.
        if (programBound || shipFogAdjusted || stateFogAdjusted) shipInterface.setupState();
        stateFogAdjusted = shipFogAdjusted;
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
        // The projection and model-view matrices are Sodium's to set, right after this in DefaultChunkRenderer.render.
        // Set transform matrix (identity if not provided)
        shipInterface.setTransformMatrix(transformMatrix != null ? transformMatrix : new Matrix4f().identity());
        // Local-to-world maps the ship-local vertex space (after sodium's chunk
        // translation) into absolute world block coordinates so the shader can
        // look up world-space block/sky lighting.
        Matrix4f localToWorld = CURRENT_LOCAL_TO_WORLD.get();
        shipInterface.setLocalToWorldMatrix(localToWorld != null ? localToWorld : new Matrix4f().identity());
        final boolean together = togetherFeatures != 0;
        // Drawn together, a ship no other is near has no AO sides instead.
        shipInterface.setShipOccluderCount(!VSGameConfig.CLIENT.isShipToWorldLightingEnabled() ? 0
            : together ? getShipOccluderList().size() : currentShipOccluders);
        shipInterface.setShipAoFaces(currentShipAoFaces);
        shipInterface.setSelfShipIndex(CURRENT_SELF_SHIP_INDEX.get());
        // The rest is the same for every ship of a pass.
        if (!programBound) return;
        int[] origin = CURRENT_RENDER_ORIGIN.get();
        if (origin != null) {
            shipInterface.setRenderOrigin(origin[0], origin[1], origin[2]);
            if (together) shipInterface.setCameraOffset(cameraOffset.x, cameraOffset.y, cameraOffset.z);
        } else {
            shipInterface.setRenderOrigin(0, 0, 0);
        }
        shipInterface.setLightSectionsSampler(LIGHT_SECTIONS_TEXTURE_UNIT);
        shipInterface.setLightLutSampler(LIGHT_LUT_TEXTURE_UNIT);
        shipInterface.setBiomeSectionsSampler(BIOME_SECTIONS_TEXTURE_UNIT);
        shipInterface.setBiomeLutSampler(BIOME_LUT_TEXTURE_UNIT);
        final boolean lighting = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        shipInterface.setShipEmitters(SHIP_EMITTER_LIST_TEXTURE_UNIT, lighting ? getShipEmitterList().size() : 0);
        shipInterface.setShipOccluderSampler(SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
        shipInterface.setWorldFromShipSamplers(
            WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT, WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        shipInterface.setFloodGridValid(lighting && VsDynamicLight.isFloodGridValid(),
            lighting && getShipEmitterList().size() > 0, !VsDynamicLight.isWithoutFlood());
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

    public static Matrix4f currentLocalToWorld() {
        return CURRENT_LOCAL_TO_WORLD.get();
    }

    public static int[] currentRenderOrigin() {
        return CURRENT_RENDER_ORIGIN.get();
    }

    /** Occluder index of the ship being drawn, or -1; see pushSelfShipIndex. */
    public static int currentSelfShipIndex() {
        return CURRENT_SELF_SHIP_INDEX.get();
    }

    public static void pushSelfShipIndex(final int index) {
        CURRENT_SELF_SHIP_INDEX.set(index);
    }

    /** Whether the ship being drawn is the first since its program was bound, so what a pass's ships share is not set yet. */
    private static boolean shipProgramJustBound = true;

    public static void setShipProgramJustBound(final boolean bound) {
        shipProgramJustBound = bound;
    }

    public static boolean shipProgramJustBound() {
        return shipProgramJustBound;
    }

    /** Whether the ship being drawn has fog of its own, and whether the bound program was last given such fog. */
    private static boolean shipFogAdjusted, stateFogAdjusted;
    /** Occluders the ship being drawn has to be shaded by; all of them, or none when no ship is near. */
    private static int currentShipOccluders;
    /** Which of its sides have another ship's voxels in front of them, a bit per face slot; see VsShipOccluderList.facesShaded. */
    private static int currentShipAoFaces;

    public static int currentShipOccluders() {
        return currentShipOccluders;
    }

    /** @param piece which piece of a split ship is being drawn, or -1 for a whole one */
    private static void pushShipOccluders(final ClientShip ship, final int piece) {
        final var occluders = getShipOccluderList();
        final boolean whole = piece < 0;
        final int first = occluders.indexOfShip(ship.getId());
        final int index = whole || first < 0 ? first : first + piece;
        pushSelfShipIndex(index);
        // A piece of a split ship is not where the ship's own transform puts it.
        currentShipAoFaces = whole ? occluders.facesShaded(ship, index) : 63;
        currentShipOccluders = currentShipAoFaces == 0 ? 0 : occluders.size();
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
        return SodiumWorldRenderer.instanceNullable() instanceof SodiumWorldRendererDuck duck
            && duck.vs$hasWorldGeometry(x, y, z);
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
//        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
//        if (renderer instanceof SodiumWorldRendererDuck duck) {
//            duck.vs$markShipRenderListsDirty();
//        }
        return;
    }

    public static void markShipSectionCacheDirty(final ClientShip ship) {
//        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
//        if (renderer instanceof SodiumWorldRendererDuck duck) {
//            duck.vs$invalidateShipSectionCache(ship);
//        }
        return;
    }

    public static void markShipSectionCacheDirty(final ClientLevel level, final int x, final int z) {
        return;
    }

    // --- Redundant-bind elision -------------------------------------------
// Sodium calls DefaultChunkRenderer.render() once per ship (and once for
// the world pass), each of which triggers begin() via the mixin. Within a
// single frame+pass, consecutive ships hitting the same shader path don't
// need glUseProgram / renderPass.startDrawing() / texture-buffer rebinds
// repeated — only the per-ship uniforms (transform, localToWorld, origin)
// actually change ship-to-ship. This state tracks what's already bound so
// MixinDefaultChunkRenderer and vsRenderLayer can skip redundant GL calls.
    private enum BoundPath { UNSET, SHIP, WORLD, VANILLA }
    private static BoundPath lastBoundPath = BoundPath.UNSET;
    private static TerrainRenderPass lastBoundPass = null;
    private static long lastBoundListsFrame = -1;
    private static long frameToken = 0;

    public static boolean needsShipProgramBind(TerrainRenderPass pass) {
        return lastBoundPath != BoundPath.SHIP || lastBoundPass != pass;
    }

    public static void recordShipProgramBound(TerrainRenderPass pass) {
        lastBoundPath = BoundPath.SHIP;
        lastBoundPass = pass;
    }

    public static boolean needsWorldProgramBind(TerrainRenderPass pass) {
        return lastBoundPath != BoundPath.WORLD || lastBoundPass != pass;
    }

    public static void recordWorldProgramBound(TerrainRenderPass pass) {
        lastBoundPath = BoundPath.WORLD;
        lastBoundPass = pass;
    }

    public static void recordVanillaBound(TerrainRenderPass pass) {
        lastBoundPath = BoundPath.VANILLA;
        lastBoundPass = pass;
    }

    /** True once per frame — the light/biome/emitter/occluder buffer textures
     *  are only re-populated once per frame (see populateWorldFromShipsForFrame,
     *  populateLightSectionStorage, populateBiomeSectionStorage), so rebinding
     *  them per-ship or per-pass is pure waste. */
    public static boolean needsListRebind() {
        return lastBoundListsFrame != frameToken;
    }

    public static void recordListsBound() {
        lastBoundListsFrame = frameToken;
    }

    /** Bumps the frame token and resets the "what's bound" tracking. Must run
     *  once per real frame — placed at the top of populateWorldFromShipsForFrame
     *  (called every tick from MixinLevelRenderer.updateDynamicLight) rather
     *  than inside vsRenderLayer, since vsRenderLayer runs 3x per frame (once
     *  per terrain pass) and would otherwise reset elision state mid-frame. */
    /**
     * The pass's program was unbound by a real end(); the next begin() must bind it again, even for the same
     * pass. Without this, a second draw in one pass (another ship, another piece of a split ship, or a blended
     * ship's other passes) skips the bind and sets its uniforms with no program in use.
     */
    public static void programEnded() {
        lastBoundPath = BoundPath.UNSET;
        lastBoundPass = null;
    }

    private static void advanceFrameToken() {
        frameToken++;
        lastBoundPath = BoundPath.UNSET;
        lastBoundPass = null;
    }

    /**
     * Forget what the elision above believes is bound, without starting a new frame. A ship portrait draws
     * outside the frame's pass sequence — often after it, with other GL work in between — so the program,
     * the pass state and the list textures the tracking remembers may all be gone; and whatever pass comes
     * after the portrait must not assume the portrait left its own state in place either.
     */
    private static void forgetBoundState() {
        lastBoundPath = BoundPath.UNSET;
        lastBoundPass = null;
        lastBoundListsFrame = frameToken - 1;
    }

    private static final ThreadLocal<Boolean> IS_LAST_SHIP_IN_BATCH = ThreadLocal.withInitial(() -> true);

    /** Set false for every ship except the last one in vsRenderLayer's loop, so
     *  the end() redirect can defer teardown until the pass is actually done
     *  rendering ships — instead of tearing down and rebuilding shader state
     *  between every consecutive ship. Defaults to true so the world pass's
     *  single, non-batched render() call always tears down normally. */
    public static void setLastShipInBatch(boolean isLast) {
        IS_LAST_SHIP_IN_BATCH.set(isLast);
    }

    public static boolean isLastShipInBatch() {
        return IS_LAST_SHIP_IN_BATCH.get();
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
        for (final var ship : nearestFirst(lists, x, y, z)) {
            final var shipList = lists.get(ship);
            if (shipList == null || !ShipRenderViews.shouldRenderShip(ship)) continue;
            if (ShipBatchRenderer.INSTANCE.drawsFarTerrainShip(ship.getId())) continue;
            final var stack = materialsEnabled ? ShipRenderViews.materialsFor(ship) : null;
            if (stack != null && stack.getBlended()) {
                if (pass != DefaultTerrainRenderPasses.TRANSLUCENT) continue;
                sort = true;
            } else if (!hasRenderableGeometryForPass(shipList, pass)) continue;
            renderableShips.add(ship);
        }
        if (sort) {
            renderableShips.sort((a, b) -> Double.compare(
                b.getRenderTransform().getPosition().distanceSquared(x, y, z),
                a.getRenderTransform().getPosition().distanceSquared(x, y, z)));
        } else if (pass == DefaultTerrainRenderPasses.TRANSLUCENT) {
            // What blends goes over what is behind it.
            java.util.Collections.reverse(renderableShips);
        }
        // Ships that differ in nothing but their transform share one begin and end of the pass (setLastShipInBatch). Not
        // under a shader pack, whose hooks on both expect each draw to have its own, nor ships with a program of their
        // own (materials, split pieces).
        final boolean shareState = !ShipRenderConfig.shaderPackActive();
        final var level = Minecraft.getInstance().level;
        if (shareState && pass != DefaultTerrainRenderPasses.TRANSLUCENT && renderableShips.size() > 1) {
            drawTogether(renderSectionManager, matrices, pass, x, y, z, commandList, renderableShips, lists,
                materialsEnabled, storage, biomeStorageLocal);
        }
        for (int i = 0; i < renderableShips.size(); i++) {
            final var ship = renderableShips.get(i);
            final var list = lists.get(ship);
            final var stack = materialsEnabled ? ShipRenderViews.materialsFor(ship) : null;
            setLastShipInBatch(!shareState || i == renderableShips.size() - 1
                || !drawsPlain(level, ship, stack) || !drawsPlain(level, renderableShips.get(i + 1),
                    materialsEnabled ? ShipRenderViews.materialsFor(renderableShips.get(i + 1)) : null));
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

    /** From the block the view's camera is in to the camera, for {@link #drawTogether}. */
    private static final org.joml.Vector3f cameraOffset = new org.joml.Vector3f();

    /**
     * Draws the ships that can be with one call ({@link ShipIndirectDraw}) and takes them off the list. Those are the ones
     * drawn whole, with the plain ship program and the pass's fog; none while something listens for each ship's draw,
     * which then has to be a draw of its own. Not for the translucent pass, whose quads are sorted, with indices per ship.
     */
    private static void drawTogether(final RenderSectionManager manager, final ChunkRenderMatrices matrices,
        final TerrainRenderPass pass, final double x, final double y, final double z, final CommandList commandList,
        final List<ClientShip> ships, final Map<ClientShip, SortedRenderLists> lists, final boolean materialsEnabled,
        final VsShipLightStorage storage, final VsShipBiomeColorStorage biomes) {
        if (!ShipIndirectDraw.isAvailable() || !anyShipShaderFeatureEnabled()
            || VSGameConfig.CLIENT.getDebugFloodPaint() >= 3
            || VSGameEvents.INSTANCE.getRenderShipSodium().getHasListeners()
            || VSGameEvents.INSTANCE.getPostRenderShipSodium().getHasListeners()) return;
        final ClientLevel level = Minecraft.getInstance().level;
        final var renderer = (DefaultChunkRenderer) ((RenderSectionManagerAccessor) manager).getChunkRenderer();
        final int originX = (int) Math.floor(x), originY = (int) Math.floor(y), originZ = (int) Math.floor(z);
        final boolean lighting = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        final Vector3d camera = new Vector3d();
        final Matrix4d toCameraRel = new Matrix4d();
        ShipIndirectDraw.begin();
        // Sodium asks the active program for an interface to set uniforms on; the smaller of the two will do for that.
        togetherFeatures = FEATURE_INDIRECT | FEATURE_NO_SHIP_AO;
        setLastShipInBatch(false);
        boolean drew = false;
        try {
            if (storage != null) storage.bind(LIGHT_SECTIONS_TEXTURE_UNIT, LIGHT_LUT_TEXTURE_UNIT);
            if (biomes != null) biomes.bind(BIOME_SECTIONS_TEXTURE_UNIT, BIOME_LUT_TEXTURE_UNIT);
            if (lighting) getShipEmitterList().bind(SHIP_EMITTER_LIST_TEXTURE_UNIT);
            pushRenderOrigin(originX, originY, originZ);
            cameraOffset.set((float) (originX - x), (float) (originY - y), (float) (originZ - z));
            for (final Iterator<ClientShip> it = ships.iterator(); it.hasNext();) {
                final ClientShip ship = it.next();
                final ShipTransform transform = ship.getRenderTransform();
                if (transform.getShipToWorldScaling().x() != 1.0
                    || !drawsPlain(level, ship, materialsEnabled ? ShipRenderViews.materialsFor(ship) : null)) continue;
                transform.getWorldToShip().transformPosition(camera.set(x, y, z));
                // As drawShipImage's localToCameraRel: ship space around the camera to the world around the camera's block.
                toCameraRel.identity().translate(-originX, -originY, -originZ).mul(transform.getShipToWorld())
                    .translate(camera);
                int index = -1;
                int faces = 0;
                if (lighting) {
                    index = getShipOccluderList().indexOfShip(ship.getId());
                    faces = getShipOccluderList().facesShaded(ship, index);
                }
                ShipIndirectDraw.ship(toCameraRel, index, faces);
                IS_RENDERING_SHIP.set(true);
                renderer.render(matrices, commandList, lists.get(ship), pass,
                    new CameraTransform(camera.x, camera.y, camera.z));
                it.remove();
            }
            ShipIndirectDraw.upload();
            final var accessor = (ShaderChunkRendererAccessor) renderer;
            // The sides no ship is in front of go first: they are the outside of a pile, and hide most of the sides that are
            // shaded, which cost the most to draw.
            for (int list = ShipIndirectDraw.PLAIN; list >= ShipIndirectDraw.SHADED; list--) {
                if (ShipIndirectDraw.isEmpty(list)) continue;
                togetherFeatures = list == ShipIndirectDraw.SHADED ? FEATURE_INDIRECT : FEATURE_INDIRECT | FEATURE_NO_SHIP_AO;
                final GlProgram<ChunkShaderInterface> program = getOrCreateShipProgram(
                    new ChunkShaderOptions(ChunkFogMode.SMOOTH, pass, accessor.getVertexType()));
                accessor.setActiveProgram(program);
                if (!drew) pass.startDrawing();
                drew = true;
                program.bind();
                setupShipShaderState(program, matrices, null, true);
                program.getInterface().setProjectionMatrix(matrices.projection());
                program.getInterface().setModelViewMatrix(matrices.modelView());
                bindListsOncePerFrame();
                ShipIndirectDraw.draw(commandList, list);
            }
        } finally {
            ShipIndirectDraw.end();
            togetherFeatures = 0;
            IS_RENDERING_SHIP.set(false);
            setLastShipInBatch(true);
            if (drew) {
                ((ShaderChunkRendererAccessor) renderer).invokeEnd(pass);
                programEnded();
            } else {
                ((ShaderChunkRendererAccessor) renderer).setActiveProgram(null);
            }
        }
    }

    /** Binds what the emitter, flood and occluder samplers read, unless another draw of this frame has. */
    public static void bindListsOncePerFrame() {
        if (!VSGameConfig.CLIENT.isShipToWorldLightingEnabled() || !needsListRebind()) return;
        getShipEmitterList().bind(SHIP_EMITTER_LIST_TEXTURE_UNIT);
        getWorldFromShipStorage().bind(WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT, WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        getShipOccluderList().bind(SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
        recordListsBound();
    }

    private static final ArrayList<ClientShip> NEAREST_FIRST = new ArrayList<>();
    private static double[] nearestKeys = new double[64];
    private static int[] nearestOrder = new int[64];
    private static Object nearestLists;
    private static long nearestFrame = -1L;

    /**
     * The ships of these lists, nearest first, so what a ship hides is not shaded before it: in a pile most faces are
     * hidden, and those between the ships are the ones with the most ship AO to work out. Worked out once for the passes
     * renderShips draws together.
     */
    private static List<ClientShip> nearestFirst(final Map<ClientShip, SortedRenderLists> lists, final double x,
        final double y, final double z) {
        if (nearestFrame == frameToken && nearestLists == lists) return NEAREST_FIRST;
        nearestFrame = frameToken;
        nearestLists = lists;
        NEAREST_FIRST.clear();
        final ClientShip[] ships = lists.keySet().toArray(new ClientShip[0]);
        if (nearestKeys.length < ships.length) {
            nearestKeys = new double[ships.length * 2];
            nearestOrder = new int[ships.length * 2];
        }
        for (int i = 0; i < ships.length; i++) {
            nearestKeys[i] = VSClientGameUtils.distanceToAabbSq(ships[i].getRenderAABB(), x, y, z);
            nearestOrder[i] = i;
        }
        it.unimi.dsi.fastutil.doubles.DoubleArrays.quickSortIndirect(nearestOrder, nearestKeys, 0, ships.length);
        for (int i = 0; i < ships.length; i++) NEAREST_FIRST.add(ships[nearestOrder[i]]);
        return NEAREST_FIRST;
    }

    /** Whether a ship is drawn whole and with the plain ship program. */
    private static boolean drawsPlain(final ClientLevel level, final ClientShip ship, final ShipMaterialStack stack) {
        return stack == null && NativeShipPieces.pieces(level, ship.getId()).isEmpty();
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
                storage, biomeStorageLocal, piece, i);
        }
    }

    /** Lightmap a portrait draws with in place of the world's, or -1; see {@link #renderShipPortrait}. */
    private static int portraitLightmap = -1;
    /** Set while {@link #renderShipPortrait} draws; the begin()/end() redirects read it. */
    private static boolean renderingPortrait;

    /** GL state around each portrait pass, logged when the {@code vs.portrait.debug} property is set. */
    private static boolean portraitDebugOn() {
        return Boolean.getBoolean("vs.portrait.debug");
    }
    private static final org.slf4j.Logger PORTRAIT_LOG = org.slf4j.LoggerFactory.getLogger("VS2-portrait");

    private static void portraitDebug(final String where) {
        final int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        final java.nio.ByteBuffer color = org.lwjgl.BufferUtils.createByteBuffer(16);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, color);
        PORTRAIT_LOG.info("[portrait-debug] {}: glError={} fbo={} program={} colorMask={}{}{}{} depthMask={} depthTest={} "
                + "blend={} cull={} viewport={},{},{},{} irisLocked={}",
            where, GL11.glGetError(), GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), color.get(0), color.get(1), color.get(2), color.get(3),
            GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK), GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
            GL11.glIsEnabled(GL11.GL_BLEND), GL11.glIsEnabled(GL11.GL_CULL_FACE),
            viewport[0], viewport[1], viewport[2], viewport[3],
            LoadedMods.getIris() && IrisCompat.isDepthColorLocked());
    }

    /**
     * Whether the chunk renderer is drawing a ship portrait. The begin() redirect then always uses the VS ship
     * program, shader pack or not, and the end() redirect ends the pass without Oculus — whose end() hook binds
     * the main framebuffer whenever a pack is loaded, which would send the rest of the portrait into the world.
     */
    public static boolean isRenderingPortrait() {
        return renderingPortrait;
    }

    /**
     * Draws one ship, whole and unculled, through the ship pass, from a camera given in world coordinates.
     * Used by ship portraits, which move their shipyard camera into the world before calling this.
     *
     * <p>Everything else is the world pass as it is: {@link #drawShipImage}, its uniforms, the ship program and
     * the storages it reads. The differences are the section list — built for the call, every section of the
     * ship, not the frame's frustum-culled one — and the managed-code bracket, since this runs outside
     * Sodium's chunk pass.
     *
     * @param lightmapOverride a texture to use as the lightmap in place of the world's, or -1
     * @return whether any pass had geometry to draw
     */
    public static boolean renderShipPortrait(final ClientShip ship, final Matrix4f projection,
        final Matrix4f modelView, final double x, final double y, final double z, final boolean opaqueOnly,
        final int lightmapOverride) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer == null) return false;
        final RenderSectionManager manager = ((SodiumWorldRendererDuck) renderer).vs$getRenderSectionManager();
        if (manager == null) return false;
        final SortedRenderLists list = ((RenderSectionManagerDuck) manager).vs$createShipPortraitLists(ship);
        if (portraitDebugOn()) PORTRAIT_LOG.info("[portrait-debug] ship {} sections listed={}", ship.getId(), list != null);
        if (list == null) return false;

        final boolean dynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        final boolean dynamicBiome = VSGameConfig.CLIENT.getDynamicShipBiomeTinting();
        final VsShipLightStorage storage = dynamicLight ? getLightStorage() : null;
        final VsShipBiomeColorStorage biomeStorageLocal = dynamicBiome ? getBiomeStorage() : null;
        // Materials as vsRenderLayer picks them. A blended stack is drawn in the translucent pass from every
        // source pass, which an opaque-only portrait never reaches, so that one goes without.
        final boolean materialsEnabled = ShipRenderViews.getMaterialTable() != null
            && !ShipRenderConfig.shaderPackActive();
        final ShipMaterialStack stack = materialsEnabled && !opaqueOnly ? ShipRenderViews.materialsFor(ship) : null;
        final boolean blended = stack != null && stack.getBlended();
        final ChunkRenderMatrices matrices = new ChunkRenderMatrices(projection, modelView);

        // Sodium's device answers only inside managed code, and exitManagedCode() switches it off whoever
        // switched it on. Enter only if nobody has: a portrait requested from inside Sodium's own pass must
        // leave the device on for the rest of that pass.
        final boolean entered = !((GLRenderDeviceAccessor) RenderDevice.INSTANCE).vs$isActive();
        if (entered) RenderDevice.enterManagedCode();
        final int atlas = RenderSystem.getShaderTexture(0);
        final int lightmap = RenderSystem.getShaderTexture(2);
        forgetBoundState();
        shipFogValid = false;
        portraitLightmap = lightmapOverride;
        renderingPortrait = true;
        CommandList commandList = null;
        boolean drew = false;
        try {
            commandList = RenderDevice.INSTANCE.createCommandList();
            RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
            RenderSystem.setShaderTexture(2, ((LightTextureAccessor) Minecraft.getInstance().gameRenderer
                .lightTexture()).vs$getLightTexture().getId());
            for (final TerrainRenderPass pass : DefaultTerrainRenderPasses.ALL) {
                if (opaqueOnly && pass == DefaultTerrainRenderPasses.TRANSLUCENT) continue;
                if (blended) {
                    if (pass != DefaultTerrainRenderPasses.TRANSLUCENT) continue;
                    for (final TerrainRenderPass source : DefaultTerrainRenderPasses.ALL) {
                        if (!hasRenderableGeometryForPass(list, source)) continue;
                        drawShipImage(manager, matrices, source, x, y, z, commandList, ship, list, stack,
                            storage, biomeStorageLocal, null, -1);
                        drew = true;
                    }
                    continue;
                }
                final boolean geometry = hasRenderableGeometryForPass(list, pass);
                if (portraitDebugOn()) portraitDebug("before " + pass + " geometry=" + geometry);
                if (!geometry) continue;
                // No piece: a portrait is of the ship in its shipyard, so it is drawn whole, once, through the
                // ship's own transform, not as the separate images a split ship shows in the world.
                drawShipImage(manager, matrices, pass, x, y, z, commandList, ship, list, stack, storage,
                    biomeStorageLocal, null, -1);
                if (portraitDebugOn()) portraitDebug("after " + pass);
                drew = true;
            }
        } finally {
            if (commandList != null) commandList.close();
            IS_RENDERING_SHIP.set(false);
            pushSelfShipIndex(-1);
            portraitLightmap = -1;
            renderingPortrait = false;
            forgetBoundState();
            shipFogValid = false;
            RenderSystem.setShaderTexture(0, atlas);
            RenderSystem.setShaderTexture(2, lightmap);
            if (entered) RenderDevice.exitManagedCode();
        }
        return drew;
    }

    private static final float[] CACHED_SHIP_FOG = new float[2];
    private static boolean shipFogValid;
    private static float shipFogInputStart = Float.NaN;
    private static float shipFogInputEnd = Float.NaN;

    private static void drawShipImage(RenderSectionManager renderSectionManager, ChunkRenderMatrices matrices,
        TerrainRenderPass pass, double x, double y, double z, CommandList commandList, ClientShip ship,
        SortedRenderLists renderList, ShipMaterialStack materials, VsShipLightStorage storage,
        VsShipBiomeColorStorage biomeStorageLocal, ShipPhysicalPiece piece, int pieceIndex) {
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

        shipFogAdjusted = fogAdjusted;
        if (fogAdjusted) {
            RenderSystem.setShaderFogStart(targetFogStart);
            RenderSystem.setShaderFogEnd(targetFogEnd);
        }

        final Vector3dc cameraShipSpace =
            (piece == null ? shipTransform.getWorldToShip() : piece.getWorldToShip()).transformPosition(new Vector3d(x, y, z));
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
        // The mesher baked this ship's own AO already; without its index the shaders would add its voxels' on top.
        // Only while the list is in use: it is deleted every frame otherwise, and asking would build it again.
        if (VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) pushShipOccluders(ship, piece == null ? -1 : pieceIndex);
        else pushSelfShipIndex(-1);
        IS_RENDERING_SHIP.set(true);

        // Bind the world-light + biome-color buffer textures so the ship
        // shader can sample them. Bound only when the corresponding feature
        // is enabled; the shaders' #ifdef gates ensure the matching sampler
        // is never read when its feature is off. They are the same for every ship,
        // so ships sharing one begin and end of the pass bind them once.
        if (needsShipProgramBind(drawingPass(pass))) {
            if (storage != null) storage.bind(LIGHT_SECTIONS_TEXTURE_UNIT, LIGHT_LUT_TEXTURE_UNIT);
            if (biomeStorageLocal != null) biomeStorageLocal.bind(BIOME_SECTIONS_TEXTURE_UNIT, BIOME_LUT_TEXTURE_UNIT);
            // Same world-from-ship storage the world chunk shader queries —
            // bound here so the ship shader can read it for ship-on-ship.
            if (VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) {
                getShipEmitterList().bind(SHIP_EMITTER_LIST_TEXTURE_UNIT);
            }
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
            if (piece != null) IrisTerrainLightingState.endCuts();
            NativeShipPieces.restore(previousPlaneTexture);
            previousPlaneTexture = -1;
            ShipMaterialUniforms.restoreTable(previousMaterialTexture, ShipMaterialUniforms.TERRAIN_TEXTURE_UNIT);
            previousMaterialTexture = -1;
            currentMaterials = null;
            IS_RENDERING_SHIP.set(false);
            if (blended) RenderSystem.depthMask(depthWrite);
            shipFogAdjusted = false;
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


    /** Whether {@link #renderShipsFirst} drew this frame's opaque ships already. */
    private static boolean shipsDrawnFirst;

    /**
     * Before the terrain's opaque layers: draws the ships' own, so that the terrain they hide is not shaded. Terrain near a
     * ship takes its AO, its shadow and its light, and is the dearest there is. Left to {@link #renderShips}, after the
     * terrain, where the order can matter to someone else: shader packs, Distant Horizons' fade, and overlay listeners.
     */
    public static void renderShipsFirst(final RenderSectionManager manager, final RenderType layer,
        final ChunkRenderMatrices matrices, final double x, final double y, final double z) {
        shipsDrawnFirst = false;
        if (layer != RenderType.solid() || ShipRenderConfig.shaderPackActive() || ShipRenderViews.hasOverlayListeners()
            || LoadedMods.getDistantHorizons()) return;
        advanceFrameToken();
        renderShipsForPass(manager, matrices, DefaultTerrainRenderPasses.SOLID, x, y, z);
        renderShipsForPass(manager, matrices, DefaultTerrainRenderPasses.CUTOUT, x, y, z);
        shipsDrawnFirst = true;
    }

    public static void renderShips(RenderSectionManager renderSectionManager, RenderType renderLayer, ChunkRenderMatrices matrices, double x, double y, double z) {
        // Ship light is rebuilt before the frame, in MixinLevelRenderer, whichever renderer draws the ships.
        SodiumCompat.advanceFrameToken();
        if (renderLayer == RenderType.solid()) {
            if (!shipsDrawnFirst) {
                renderShipsForPass(renderSectionManager, matrices, DefaultTerrainRenderPasses.SOLID, x, y, z);
                renderShipsForPass(renderSectionManager, matrices, DefaultTerrainRenderPasses.CUTOUT, x, y, z);
            }
            shipsDrawnFirst = false;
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
        // Around every piece of a split ship, not just the one its own box is about.
        final AABBdc box = ShipImage.bounds(Minecraft.getInstance().level, ship);
        if (box == null) return null;
        return target.render(terrain, box, () -> {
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
            setLastShipInBatch(true);
            pushSelfShipIndex(-1);
        }
    }

    public static GlProgram<ChunkShaderInterface> getOrCreateWorldProgram(ChunkShaderOptions options) {
        final ShaderCacheKey key = new ShaderCacheKey(programOptions(options), worldFeatureBits());
        GlProgram<WorldThing> program = cachedWorldPrograms.get(key);
        if (program == null) {
            program = finishWorldProgram(key);
            cachedWorldPrograms.put(key, program);
        }
        return (GlProgram<ChunkShaderInterface>) (Object) program;
    }

    private static int worldFeatureBits() {
        // The world shader has one VS feature of its own — the flood-grid gate — so it needs the same
        // (options, features) cache key the ship shader uses, not options alone.
        int features = VsDynamicLight.isGpuFloodActive() ? FEATURE_FLOOD_GRID : 0;
        if (features != 0) {
            int paint = VSGameConfig.CLIENT.getDebugFloodPaint();
            if (paint == 1) features |= FEATURE_DEBUG_FLOOD_1;
            else if (paint >= 2) features |= FEATURE_DEBUG_FLOOD_2;
        }
        features |= aoFeatures();
        if (ShipShadowRenderer.isInUse()) features |= FEATURE_SHADOW_MAP;
        return features;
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
        wt.setWorldFromShipSamplers(
            WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT, WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        wt.setFloodGridValid(lighting && VsDynamicLight.isFloodGridValid(), !VsDynamicLight.isWithoutFlood());
    }

    /**
     * Vertex inputs of the chunk programs, by the name each 0.5-generation runtime declares them under, with the
     * location the vertex format feeds. Fabric Sodium 0.5.13's {@code chunk_vertex.glsl} says {@code a_Position} /
     * {@code a_LightAndData}; Embeddium (Forge) says {@code a_PosId} / {@code a_LightCoord}. Our VSHs import whichever
     * is installed, so both spellings are bound: binding a name the program lacks is a no-op. Binding only one set left
     * Embeddium's position and light inputs at driver-chosen locations. NVIDIA and Mesa happen to choose 0 and 3, but
     * the AMD driver on a Radeon Pro Vega 20 did not, so every chunk vertex read its position from the light bytes
     * and world and ship terrain vanished.
     */
    private static final String[] CHUNK_ATTRIBUTE_NAMES = {
        "a_Position", "a_PosId", "a_Color", "a_TexCoord", "a_LightAndData", "a_LightCoord"};
    private static final int[] CHUNK_ATTRIBUTE_LOCATIONS = {
        ChunkShaderBindingPoints.ATTRIBUTE_POSITION, ChunkShaderBindingPoints.ATTRIBUTE_POSITION,
        ChunkShaderBindingPoints.ATTRIBUTE_COLOR, ChunkShaderBindingPoints.ATTRIBUTE_TEXTURE,
        ChunkShaderBindingPoints.ATTRIBUTE_LIGHT_MATERIAL_INDEX,
        ChunkShaderBindingPoints.ATTRIBUTE_LIGHT_MATERIAL_INDEX};

    /**
     * Where the vertex arrays feed each chunk input for meshes of this vertex type. Sodium's binding points, except
     * under Oculus's extended format: its region arrays put the same four inputs one location up (and its own after
     * them), so a VS program built for those meshes has to ask for them there or it reads every input from the wrong
     * slot and draws nothing at all.
     */
    private static int[] chunkAttributeLocations(final ChunkShaderOptions options) {
        final int[] iris = LoadedMods.getIris() ? IrisCompat.extendedChunkAttributeLocations(options.vertexType()) : null;
        return iris != null ? iris : CHUNK_ATTRIBUTE_LOCATIONS;
    }

    /**
     * Crashes when a chunk program's vertex input is not at the location the vertex format feeds. A runtime renaming
     * its inputs again would otherwise leave them at driver-chosen locations, which renders on some drivers and
     * draws garbage on others.
     */
    private static <T> GlProgram<T> verifyChunkAttributes(final GlProgram<T> program, final String path,
        final int[] locations) {
        final int handle = program.handle();
        final int count = GL20.glGetProgrami(handle, GL20.GL_ACTIVE_ATTRIBUTES);
        final StringBuilder wrong = new StringBuilder();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer size = stack.mallocInt(1);
            final IntBuffer type = stack.mallocInt(1);
            for (int i = 0; i < count; i++) {
                final String name = GL20.glGetActiveAttrib(handle, i, size, type);
                if (name.startsWith("gl_")) continue;
                final int location = GL20.glGetAttribLocation(handle, name);
                int expected = -1;
                for (int k = 0; k < CHUNK_ATTRIBUTE_NAMES.length; k++) {
                    if (CHUNK_ATTRIBUTE_NAMES[k].equals(name)) expected = locations[k];
                }
                if (location != expected) {
                    wrong.append(' ').append(name).append('=').append(location)
                        .append(expected < 0 ? " (unknown name)" : " (want " + expected + ")");
                }
            }
        }
        if (wrong.length() > 0) {
            program.delete();
            throw new IllegalStateException("VS chunk shader " + path + ": vertex inputs not at sodium's binding points:"
                + wrong + " (the installed sodium/embeddium renamed its chunk_vertex.glsl inputs?)");
        }
        return program;
    }

    /**
     * One of VS's chunk shader stages, through {@link VsShaderSource} (VS's imports and the generation conditionals
     * settled) and then Sodium's parser (the program's defines, Sodium's own imports).
     */
    private static String vsShaderSource(final String path, final ShaderConstants constants,
        final Map<String, String> includes, final boolean indirect) {
        final String source = VsShaderSource.load(path, VsShaderSource.SODIUM_05, includes);
        return ShaderParser.parseShader(indirect ? VsShaderSource.indirect(source) : source, constants);
    }

    private static VsProgramBuild startWorldProgram(final ChunkShaderOptions options, final int features) {
        final ShaderConstants constants = createWorldShaderConstants(options, features);
        return VsProgramBuild.start("chunk/world", vsShaderSource("chunk/world.vsh", constants, Map.of(), false),
            vsShaderSource("chunk/world.fsh", constants, Map.of(), false),
            CHUNK_ATTRIBUTE_NAMES, chunkAttributeLocations(options), ChunkShaderBindingPoints.FRAG_COLOR);
    }

    private static ShaderConstants createWorldShaderConstants(ChunkShaderOptions options,
            int features) {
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
        if ((features & FEATURE_FLOOD_GRID) != 0) builder.add("VS_FLOOD_GRID");
        if ((features & FEATURE_DEBUG_FLOOD_1) != 0) builder.add("VS_DEBUG_FLOOD", "1");
        if ((features & FEATURE_DEBUG_FLOOD_2) != 0) builder.add("VS_DEBUG_FLOOD", "2");
        if ((features & FEATURE_DEBUG_SHIP_LIGHT) != 0) builder.add("VS_DEBUG_SHIP_LIGHT", VSGameConfig.CLIENT.getDebugFloodPaint() == 4 ? "4" : "3");
        if ((features & FEATURE_NO_AO_MERGE) != 0) builder.add("VS_NO_AO_MERGE");
        if ((features & FEATURE_AO_MERGE_FAST) != 0) builder.add("VS_AO_MERGE_FAST");
        if ((features & FEATURE_AO_LOD_DITHER) != 0) builder.add("VS_AO_LOD_DITHER");
        if ((features & FEATURE_SHADOW_MAP) != 0) builder.add("VS_SHIP_SHADOW_MAP");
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
        return VSGameConfig.CLIENT.isShipToWorldShaderEnabled();
    }

    private static VsProgramBuild startShipProgram(final ChunkShaderOptions options, final int features) {
        final ShaderConstants constants = createShipShaderConstants(options, features);
        final boolean indirect = (features & FEATURE_INDIRECT) != 0;
        final Map<String, String> includes = (features & FEATURE_MATERIAL) == 0 ? Map.of()
            : ShipMaterials.terrainInclude(Minecraft.getInstance().getResourceManager());
        return VsProgramBuild.start("chunk/ship", vsShaderSource("chunk/ship.vsh", constants, Map.of(), indirect),
            vsShaderSource("chunk/ship.fsh", constants, includes, indirect),
            CHUNK_ATTRIBUTE_NAMES, chunkAttributeLocations(options), ChunkShaderBindingPoints.FRAG_COLOR);
    }

    // These return Sodium's own type: the dev launcher merges the types a variable can hold by loading them, and one
    // generation's are missing when the other runs.
    private static GlProgram<ShipThing> finishShipProgram(final ShaderCacheKey key) {
        final VsProgramBuild started = shipBuilds.remove(key);
        final VsProgramBuild build = started != null ? started : startShipProgram(key.options(), key.vsFeatureBits());
        return verifyChunkAttributes(new VsProgram<>(build.finish(),
            shader -> new ShipThing(shader, key.options(), key.vsFeatureBits())), "chunk/ship",
            chunkAttributeLocations(key.options()));
    }

    private static GlProgram<WorldThing> finishWorldProgram(final ShaderCacheKey key) {
        final VsProgramBuild started = worldBuilds.remove(key);
        final VsProgramBuild build = started != null ? started : startWorldProgram(key.options(), key.vsFeatureBits());
        return verifyChunkAttributes(new VsProgram<>(build.finish(),
            shader -> new WorldThing(shader, key.options(), key.vsFeatureBits())), "chunk/world",
            chunkAttributeLocations(key.options()));
    }

    /** Sodium's program object around one of VS's. */
    private static final class VsProgram<T> extends GlProgram<T> {
        VsProgram(final int program, final Function<ShaderBindingContext, T> shaderInterface) {
            super(program, shaderInterface);
        }
    }

    /**
     * Starts building every program that drawing the world and ships with today's settings takes, for a renderer of
     * this vertex type, so that they are ready, or on their way, when they are first drawn with.
     */
    public static void startPrograms(final ChunkVertexType vertexType) {
        if (ShipRenderConfig.shaderPackActive() || !VsProgramBuild.inParallel()) return;
        for (final TerrainRenderPass pass : DefaultTerrainRenderPasses.ALL) {
            final ChunkShaderOptions options = programOptions(
                new ChunkShaderOptions(ChunkFogMode.SMOOTH, pass, vertexType));
            if (shouldUseWorldFromShipShader()) startWorldProgram(new ShaderCacheKey(options, worldFeatureBits()));
            final int ship = computeFeatureBits();
            if ((ship & ~FEATURE_AO_BITS) == 0) continue;
            if (pass.isReverseOrder() || !ShipIndirectDraw.isAvailable()) {
                startShipProgram(new ShaderCacheKey(options, ship));
            } else {
                startShipProgram(new ShaderCacheKey(options, ship | FEATURE_INDIRECT));
                startShipProgram(new ShaderCacheKey(options, ship | FEATURE_INDIRECT | FEATURE_NO_SHIP_AO));
            }
        }
    }

    private static void startWorldProgram(final ShaderCacheKey key) {
        if (cachedWorldPrograms.containsKey(key)) return;
        worldBuilds.computeIfAbsent(key, k -> startWorldProgram(k.options(), k.vsFeatureBits()));
    }

    private static void startShipProgram(final ShaderCacheKey key) {
        if (cachedPrograms.containsKey(key)) return;
        shipBuilds.computeIfAbsent(key, k -> startShipProgram(k.options(), k.vsFeatureBits()));
    }

    /**
     * The options with a pass standing for all that ask the same of a program, which is only whether it discards: solid
     * and translucent terrain draw with one program instead of each having the driver build the same one.
     */
    private static ChunkShaderOptions programOptions(final ChunkShaderOptions options) {
        return new ChunkShaderOptions(options.fog(), options.pass().supportsFragmentDiscard()
            ? DefaultTerrainRenderPasses.CUTOUT : DefaultTerrainRenderPasses.SOLID, options.vertexType());
    }

    private static ShaderConstants createShipShaderConstants(ChunkShaderOptions options, int features) {
        ShaderConstants.Builder builder = ShaderConstants.builder();

        // With no lighting feature on, the mesher packs nothing into the colours. The AO bits are options of ship AO,
        // set whether or not there is any.
        final boolean nativeColor = (features & ~(FEATURE_MATERIAL | FEATURE_MASK | FEATURE_PIECE | FEATURE_AO_BITS)) == 0;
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
        if ((features & FEATURE_FLOOD_GRID) != 0) builder.add("VS_FLOOD_GRID");
        if ((features & FEATURE_NO_AO_MERGE) != 0) builder.add("VS_NO_AO_MERGE");
        if ((features & FEATURE_AO_MERGE_FAST) != 0) builder.add("VS_AO_MERGE_FAST");
        if ((features & FEATURE_AO_LOD_DITHER) != 0) builder.add("VS_AO_LOD_DITHER");
        if ((features & FEATURE_SHADOW_MAP) != 0) builder.add("VS_SHIP_SHADOW_MAP");

        if ((features & FEATURE_NO_SHIP_AO) != 0) builder.add("VS_NO_SHIP_AO");
        if ((features & FEATURE_PIECE) != 0) builder.add("VS_NATIVE_PIECE");
        if ((features & FEATURE_MASK) != 0) builder.add("VS_TERRAIN_MASK");
        if (nativeColor) builder.add("VS_NATIVE_SHIP_COLOR");
        if ((features & FEATURE_MATERIAL) != 0) builder.add("VS_MATERIAL_TERRAIN");
        return builder.build();
    }
}
