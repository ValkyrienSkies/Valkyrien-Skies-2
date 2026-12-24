package org.valkyrienskies.mod.compat.sodium09;

import org.valkyrienskies.mod.compat.sodium.shader.VsProgramBuild;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import java.util.function.Function;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.RenderDevice;
import net.caffeinemc.mods.sodium.client.gl.shader.GlProgram;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderConstants;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderParser;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkStatus;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkFogMode;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderBindingPoints;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.util.iterator.ByteIterator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.primitives.AABBdc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.api.render.ShipGeometryMask;
import org.valkyrienskies.mod.client.render.ShipMaskTerrain;
import org.valkyrienskies.mod.client.render.ShipMaterialStack;
import org.valkyrienskies.mod.client.render.ShipMaterials;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.ShipAoLodTransition;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.valkyrienskies.mod.common.render.ShipImage;
import org.valkyrienskies.mod.common.render.ShipRenderConfig;
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer;
import org.valkyrienskies.mod.common.render.batched.ShipMaskBindings;
import org.valkyrienskies.mod.common.render.batched.ShipMaskTarget;
import org.valkyrienskies.mod.common.render.batched.ShipMaterialUniforms;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import org.valkyrienskies.mod.common.render.batched.ShipSectionMesh;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.hooks.VSGameEvents.ShipRenderEventSodium;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.sodium.shader.VsShaderSource;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipBiomeColorStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipDrawList;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipEmitterList;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipLightStorage;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipOccluderList;
import org.valkyrienskies.mod.compat.sodium.shader.VsWorldFromShipLightStorage;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixin.mod_compat.sodium09.ShaderChunkRendererAccessor;
import org.valkyrienskies.mod.mixin.mod_compat.sodium09.SodiumWorldRendererAccessor;
import org.valkyrienskies.mod.mixin.mod_compat.sodium09.UniformBufferManagerAccessor;
import org.valkyrienskies.mod.mixinducks.mod_compat.sodium09.RenderSectionManagerDuck;

/**
 * Sodium 0.9 flavour of the ship terrain renderer.
 *
 * <p>The shape is the same as the 0.5 compat layer — build a render list per ship, then draw each ship
 * with sodium's own chunk renderer under a ship-space model-view — but three things changed underneath
 * and drive most of the differences here:
 *
 * <ul>
 *   <li>The projection and model-view matrices no longer live in plain uniforms. They sit in the
 *       {@code u_Globals} uniform block, which {@link UniformBufferManager} writes once per frame. Each
 *       ship needs its own model-view, so we clear that once-per-frame latch and rewrite the block per
 *       ship, then restore the world's matrices before handing control back.</li>
 *   <li>Draw-command batches are cached per region and pass. The cache is oblivious to which render list
 *       filled it, so it has to be dropped around every ship draw — see
 *       {@link ShipRenderLists#invalidateCachedBatches}.</li>
 *   <li>{@code ChunkShaderInterface} became an interface and gained {@code setRegionData}; the VS
 *       programs extend sodium's {@code DefaultShaderInterface} rather than reimplementing it.</li>
 * </ul>
 *
 * <p>Everything that does not touch sodium — the light, biome, emitter and occluder storages — is shared
 * with the 0.5 layer through {@link VsDynamicLight}.
 */
public class SodiumCompat {
    /**
     * Composite cache key for ship shader programs. Sodium's {@link ChunkShaderOptions} alone isn't
     * enough — our shaders branch on compile-time defines derived from VS config, so we need a separate
     * compiled program per combination.
     */
    private record ShaderCacheKey(ChunkShaderOptions options, int vsFeatureBits) {
    }

    /**
     * Bit flags for VS-specific shader feature defines. Package-visible because {@link ShipThing} needs
     * them at construction to decide which uniforms to bind.
     */
    static final int FEATURE_BIOME = 1;
    static final int FEATURE_LIGHT = 2;
    static final int FEATURE_SHADE = 4;
    /**
     * Ship FSH also queries the world-from-ship storage (populated for the world chunk shader) so ship-A
     * voxels can shadow / illuminate ship-B.
     */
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

    /** The program also draws a material registered through the API, a ship's mask, or a piece of a split ship. */
    private static final int FEATURE_MATERIAL = 1 << 16;
    private static final int FEATURE_MASK = 1 << 17;
    private static final int FEATURE_PIECE = 1 << 18;
    /** Many ships in one draw, their transforms in a buffer; see {@link ShipIndirectDraw}. */
    static final int FEATURE_INDIRECT = 1 << 19;
    /** With FEATURE_INDIRECT: the draws are of sides no other ship is in front of, so the program has no ship AO. */
    static final int FEATURE_NO_SHIP_AO = 1 << 20;
    /** The program getOrCreateShipProgram is asked for: 0, or the two features above. */
    private static int togetherFeatures;

    /** What the ship being drawn has besides its transform; see drawShip. None of it for a ship drawn whole and plain. */
    private static ShipMaterialStack currentMaterials;
    private static final Vector3d materialOrigin = new Vector3d();
    private static int previousMaterialTexture = -1;
    private static ShipPhysicalPiece currentPiece;
    private static final Vector3d pieceCamera = new Vector3d();
    private static int previousPlaneTexture = -1;
    /** 0 while drawing the world; 1 for a mask's opaque layers, 2 for what is as solid in it as the texture is. */
    private static int maskMode;
    /** Draws into the framebuffer and with the state the mask set up, where Sodium's passes bring their own. */
    private static final TerrainRenderPass MASK_PASS = new TerrainRenderPass(RenderType.solid(), false, false) {
        @Override
        public void startDrawing() {
        }

        @Override
        public void endDrawing() {
        }
    };

    /** The pass whose GL state a draw of {@code source}'s geometry gets. */
    public static TerrainRenderPass drawingPass(final TerrainRenderPass source) {
        if (maskMode != 0) return MASK_PASS;
        return currentMaterials != null && currentMaterials.getBlended() ? DefaultTerrainRenderPasses.TRANSLUCENT : source;
    }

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

    private static final Map<ShaderCacheKey, GlProgram<ShipThing>> cachedPrograms = new HashMap<>();
    private static final Map<ShaderCacheKey, GlProgram<WorldThing>> cachedWorldPrograms = new HashMap<>();
    /** Programs the driver is building; see {@link #startPrograms}. */
    private static final Map<ShaderCacheKey, VsProgramBuild> shipBuilds = new HashMap<>(), worldBuilds = new HashMap<>();

    private static final ThreadLocal<Matrix4f> CURRENT_TRANSFORM = new ThreadLocal<>();
    private static final ThreadLocal<Matrix4f> CURRENT_LOCAL_TO_WORLD = new ThreadLocal<>();
    private static final ThreadLocal<int[]> CURRENT_RENDER_ORIGIN = new ThreadLocal<>();
    /** Per-frame occluder-list index of the ship currently being drawn; -1 when drawing anything else. */
    private static final ThreadLocal<Integer> CURRENT_SELF_SHIP_INDEX = ThreadLocal.withInitial(() -> -1);
    private static final ThreadLocal<Boolean> IS_RENDERING_SHIP = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Boolean> IS_LAST_SHIP_IN_BATCH = ThreadLocal.withInitial(() -> true);

    // Texture units for the VS buffer textures. Sodium 0.9 uses units 0, 1 and 2 (block atlas, lightmap
    // and the per-section time buffer, see ChunkShaderTextureSlot); everything below starts past those
    // and matches the units the 0.5 layer picked, so the shaders' sampler bindings are identical.
    public static final int LIGHT_SECTIONS_TEXTURE_UNIT = VsDynamicLight.LIGHT_SECTIONS_TEXTURE_UNIT;
    public static final int LIGHT_LUT_TEXTURE_UNIT = VsDynamicLight.LIGHT_LUT_TEXTURE_UNIT;
    public static final int BIOME_SECTIONS_TEXTURE_UNIT = VsDynamicLight.BIOME_SECTIONS_TEXTURE_UNIT;
    public static final int BIOME_LUT_TEXTURE_UNIT = VsDynamicLight.BIOME_LUT_TEXTURE_UNIT;
    public static final int WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT =
        VsDynamicLight.WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT;
    public static final int WORLD_FROM_SHIP_LUT_TEXTURE_UNIT = VsDynamicLight.WORLD_FROM_SHIP_LUT_TEXTURE_UNIT;
    public static final int SHIP_EMITTER_LIST_TEXTURE_UNIT = VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT;
    public static final int SHIP_OCCLUDER_LIST_TEXTURE_UNIT = VsDynamicLight.SHIP_OCCLUDER_LIST_TEXTURE_UNIT;

    private static final double WORLD_FROM_SHIP_VISIBILITY_PADDING = 32.0;

    // --- Storages (shared with the 0.5 layer) ------------------------------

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
        if (RenderSystem.isOnRenderThread()) {
            final boolean entered = enterManagedCode();
            try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
                ShipIndirectDraw.delete(commandList);
            } finally {
                if (entered) RenderDevice.exitManagedCode();
            }
        }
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

    /**
     * Frustum test for an arbitrary world-space box.
     *
     * <p>0.9's {@code Viewport#isBoxVisible} only takes a section origin — the padded radius is fixed at
     * one chunk section — so an arbitrary AABB has to go through {@code isBoxVisibleDirect}, which works
     * in camera-relative floats and takes a single half-extent. We pass the largest half-extent, making
     * the test conservative (never culls something visible).
     */
    private static boolean isExpandedAabbVisible(final Viewport viewport, final AABBdc aabb, final double padding) {
        final CameraTransform camera = viewport.getTransform();

        final double centerX = (aabb.minX() + aabb.maxX()) * 0.5;
        final double centerY = (aabb.minY() + aabb.maxY()) * 0.5;
        final double centerZ = (aabb.minZ() + aabb.maxZ()) * 0.5;

        final double halfX = (aabb.maxX() - aabb.minX()) * 0.5 + padding;
        final double halfY = (aabb.maxY() - aabb.minY()) * 0.5 + padding;
        final double halfZ = (aabb.maxZ() - aabb.minZ()) * 0.5 + padding;

        return viewport.isBoxVisibleDirect(
            (float) (centerX - camera.x),
            (float) (centerY - camera.y),
            (float) (centerZ - camera.z),
            (float) Math.max(halfX, Math.max(halfY, halfZ)));
    }

    // --- Shader programs ---------------------------------------------------

    /** Snapshot the VS shader-feature config bits at program-build time. */
    private static int computeFeatureBits() {
        int bits = 0;
        if (VSGameConfig.CLIENT.getDynamicShipBiomeTinting()) {
            bits |= FEATURE_BIOME;
        }
        if (VSGameConfig.CLIENT.getDynamicShipLighting()) {
            bits |= FEATURE_LIGHT;
        }
        if (VSGameConfig.CLIENT.getBetterVanillaShipShading()) {
            bits |= FEATURE_SHADE;
        }
        bits |= aoFeatures();
        if (VSGameConfig.CLIENT.getDynamicShipToWorldLighting()) {
            bits |= FEATURE_SHIP_ON_SHIP;
            // The flood grid only ever gates ship-on-ship light, so it rides along with that bit.
            if (VsDynamicLight.isGpuFloodActive()) {
                bits |= FEATURE_FLOOD_GRID;
            }
        }
        return bits;
    }

    /**
     * True iff at least one of the ship-shader features is enabled. When false there's no reason to swap
     * in the VS ship shader at all — the mesher mixin's gates fall through to sodium's native vertex
     * encoding and sodium's stock chunk shader renders ship blocks correctly.
     */
    public static boolean anyShipShaderFeatureEnabled() {
        return currentPiece != null || maskMode != 0 || currentMaterials != null
            || (computeFeatureBits() & ~FEATURE_AO_BITS) != 0;
    }

    @SuppressWarnings("unchecked")
    public static GlProgram<ChunkShaderInterface> getOrCreateShipProgram(final ChunkShaderOptions options) {
        int features = computeFeatureBits() | (currentMaterials == null ? 0 : FEATURE_MATERIAL)
            | (maskMode == 0 ? 0 : FEATURE_MASK) | (currentPiece == null ? 0 : FEATURE_PIECE) | togetherFeatures;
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

    @SuppressWarnings("unchecked")
    public static GlProgram<ChunkShaderInterface> getOrCreateWorldProgram(final ChunkShaderOptions options) {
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
            final int paint = VSGameConfig.CLIENT.getDebugFloodPaint();
            if (paint == 1) {
                features |= FEATURE_DEBUG_FLOOD_1;
            } else if (paint >= 2) {
                features |= FEATURE_DEBUG_FLOOD_2;
            }
        }
        return features | aoFeatures();
    }

    /**
     * True when ship-to-world dynamic lighting should override sodium's stock chunk shader. Gated only
     * on the config because the mesher mixin repacks the vertex colour for world chunks whenever the
     * config is on; sodium's stock shader would misinterpret those bits, so the swap MUST stay aligned
     * with the packing — no "skip when no ships are nearby" optimisation. The world shader runs fine
     * with empty storage (LUT lookups return 0, emitter loop runs 0 times, no visible effect).
     */
    public static boolean shouldUseWorldFromShipShader() {
        return VSGameConfig.CLIENT.getDynamicShipToWorldLighting();
    }

    private static final String[] CHUNK_ATTRIBUTE_NAMES = {"a_Position", "a_Color", "a_TexCoord", "a_LightAndData"};
    private static final int[] CHUNK_ATTRIBUTE_LOCATIONS = {ChunkShaderBindingPoints.ATTRIBUTE_POSITION,
        ChunkShaderBindingPoints.ATTRIBUTE_COLOR, ChunkShaderBindingPoints.ATTRIBUTE_TEXTURE,
        ChunkShaderBindingPoints.ATTRIBUTE_LIGHT_MATERIAL_INDEX};

    private static VsProgramBuild startShipProgram(final ChunkShaderOptions options, final int features) {
        final ShaderConstants constants = createShaderConstants(options, features);
        final Map<String, String> includes = (features & FEATURE_MATERIAL) == 0 ? Map.of()
            : ShipMaterials.terrainInclude(Minecraft.getInstance().getResourceManager());
        final boolean indirect = (features & FEATURE_INDIRECT) != 0;
        return VsProgramBuild.start("chunk/ship", vsShaderSource("chunk/ship.vsh", constants, Map.of(), indirect),
            vsShaderSource("chunk/ship.fsh", constants, includes, indirect),
            CHUNK_ATTRIBUTE_NAMES, CHUNK_ATTRIBUTE_LOCATIONS, ChunkShaderBindingPoints.FRAG_COLOR);
    }

    private static VsProgramBuild startWorldProgram(final ChunkShaderOptions options, final int features) {
        final ShaderConstants constants = createShaderConstants(options, features);
        return VsProgramBuild.start("chunk/world", vsShaderSource("chunk/world.vsh", constants, Map.of(), false),
            vsShaderSource("chunk/world.fsh", constants, Map.of(), false),
            CHUNK_ATTRIBUTE_NAMES, CHUNK_ATTRIBUTE_LOCATIONS, ChunkShaderBindingPoints.FRAG_COLOR);
    }

    // These return Sodium's own type: the dev launcher merges the types a variable can hold by loading them, and one
    // generation's are missing when the other runs.
    private static GlProgram<ShipThing> finishShipProgram(final ShaderCacheKey key) {
        final VsProgramBuild started = shipBuilds.remove(key);
        final VsProgramBuild build = started != null ? started : startShipProgram(key.options(), key.vsFeatureBits());
        return new VsProgram<>(build.finish(),
            shader -> new ShipThing(shader, key.options(), key.vsFeatureBits()));
    }

    private static GlProgram<WorldThing> finishWorldProgram(final ShaderCacheKey key) {
        final VsProgramBuild started = worldBuilds.remove(key);
        final VsProgramBuild build = started != null ? started : startWorldProgram(key.options(), key.vsFeatureBits());
        return new VsProgram<>(build.finish(),
            shader -> new WorldThing(shader, key.options(), key.vsFeatureBits()));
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
            if (pass.isTranslucent() || !VsShipDrawList.isAvailable()) {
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

    /**
     * One of VS's chunk shader stages, through {@link VsShaderSource} (VS's imports and the generation conditionals
     * settled, read through VS's own class loader: on Forge, Sodium's loader cannot see VS's resources) and then
     * Sodium's parser (the program's defines, Sodium's own imports).
     */
    private static String vsShaderSource(final String path, final ShaderConstants constants,
        final Map<String, String> includes, final boolean indirect) {
        final String source = VsShaderSource.load(path, VsShaderSource.SODIUM_09, includes);
        return ShaderParser.parseShader(indirect ? VsShaderSource.indirect(source) : source, constants).src();
    }

    /**
     * Reproduces sodium's own {@code ShaderChunkRenderer#createShaderConstants} and adds the VS feature
     * defines. Kept as an explicit copy rather than parsing {@code options.constants()} back apart: 0.9
     * builds the constant set from the fog mode and the pass, and both are reachable from here.
     */
    private static ShaderConstants createShaderConstants(final ChunkShaderOptions options, final int features) {
        final ShaderConstants.Builder builder = ShaderConstants.builder();
        builder.addAll(options.fog().getDefines());

        if (options.pass().supportsFragmentDiscard()) {
            builder.add("USE_FRAGMENT_DISCARD");
        }

        builder.add("USE_VERTEX_COMPRESSION");

        // VS-specific feature defines, gated by config. Compile-time `#ifdef` in the VSH/FSH means
        // disabled features cost nothing on the GPU.
        if ((features & FEATURE_BIOME) != 0) {
            builder.add("VS_DYNAMIC_BIOME");
        }
        if ((features & FEATURE_LIGHT) != 0) {
            builder.add("VS_DYNAMIC_LIGHT");
        }
        if ((features & FEATURE_SHADE) != 0) {
            builder.add("VS_DYNAMIC_SHADE");
        }
        if ((features & FEATURE_SHIP_ON_SHIP) != 0) {
            builder.add("VS_SHIP_ON_SHIP");
        }
        if ((features & FEATURE_FLOOD_GRID) != 0) {
            builder.add("VS_FLOOD_GRID");
        }
        if ((features & FEATURE_DEBUG_FLOOD_1) != 0) {
            builder.add("VS_DEBUG_FLOOD", "1");
        }
        if ((features & FEATURE_DEBUG_FLOOD_2) != 0) {
            builder.add("VS_DEBUG_FLOOD", "2");
        }
        if ((features & FEATURE_DEBUG_SHIP_LIGHT) != 0) {
            builder.add("VS_DEBUG_SHIP_LIGHT", VSGameConfig.CLIENT.getDebugFloodPaint() == 4 ? "4" : "3");
        }
        if ((features & FEATURE_NO_AO_MERGE) != 0) {
            builder.add("VS_NO_AO_MERGE");
        }
        if ((features & FEATURE_AO_MERGE_FAST) != 0) {
            builder.add("VS_AO_MERGE_FAST");
        }
        if ((features & FEATURE_AO_LOD_DITHER) != 0) {
            builder.add("VS_AO_LOD_DITHER");
        }
        if ((features & FEATURE_NO_SHIP_AO) != 0) {
            builder.add("VS_NO_SHIP_AO");
        }
        if ((features & FEATURE_PIECE) != 0) {
            builder.add("VS_NATIVE_PIECE");
        }
        if ((features & FEATURE_MASK) != 0) {
            builder.add("VS_TERRAIN_MASK");
        }
        if ((features & FEATURE_MATERIAL) != 0) {
            builder.add("VS_MATERIAL_TERRAIN");
        }
        // With no lighting feature on, the mesher packs nothing into the colours. The AO bits are options of ship AO,
        // set whether or not there is any. For the world program, which has no such mode, the name means nothing.
        if ((features & ~(FEATURE_MATERIAL | FEATURE_MASK | FEATURE_PIECE | FEATURE_AO_BITS)) == 0) {
            builder.add("VS_NATIVE_SHIP_COLOR");
        }

        return builder.build();
    }

    public static void setupShipShaderState(final GlProgram<ChunkShaderInterface> program,
        final Matrix4fc transformMatrix) {
        final ShipThing shipInterface = (ShipThing) program.getInterface();

        if (currentPiece != null) {
            previousPlaneTexture = NativeShipPieces.bind(program.handle(), currentPiece, pieceCamera.x, pieceCamera.y,
                pieceCamera.z);
        }
        if (maskMode != 0) {
            GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "vs_MaskMode"), maskMode);
        }
        if (currentMaterials != null) {
            if (shipInterface.materials == null) shipInterface.materials = new ShipMaterialUniforms(program.handle());
            final ShipMaterialUniforms uniforms = shipInterface.materials;
            previousMaterialTexture =
                uniforms.bindTable(currentMaterials.getTable(), ShipMaterialUniforms.TERRAIN_TEXTURE_UNIT);
            uniforms.select(currentMaterials);
            uniforms.origin((float) materialOrigin.x, (float) materialOrigin.y, (float) materialOrigin.z);
            if (maskMode == 0 && currentMaterials.getBlended()) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
            }
        }

        shipInterface.setTransformMatrix(transformMatrix != null ? transformMatrix : new Matrix4f().identity());

        // Local-to-world maps the ship-local vertex space (after sodium's chunk translation) into
        // absolute world block coordinates so the shader can look up world-space block/sky lighting.
        final Matrix4f localToWorld = CURRENT_LOCAL_TO_WORLD.get();
        shipInterface.setLocalToWorldMatrix(localToWorld != null ? localToWorld : new Matrix4f().identity());

        final int[] origin = CURRENT_RENDER_ORIGIN.get();
        if (origin != null) {
            shipInterface.setRenderOrigin(origin[0], origin[1], origin[2]);
        } else {
            shipInterface.setRenderOrigin(0, 0, 0);
        }

        shipInterface.setLightSectionsSampler(LIGHT_SECTIONS_TEXTURE_UNIT);
        shipInterface.setLightLutSampler(LIGHT_LUT_TEXTURE_UNIT);
        shipInterface.setBiomeSectionsSampler(BIOME_SECTIONS_TEXTURE_UNIT);
        shipInterface.setBiomeLutSampler(BIOME_LUT_TEXTURE_UNIT);
        shipInterface.setShipEmitters(SHIP_EMITTER_LIST_TEXTURE_UNIT, getShipEmitterList().size());
        shipInterface.setShipOccluders(SHIP_OCCLUDER_LIST_TEXTURE_UNIT,
            !VSGameConfig.CLIENT.isShipToWorldLightingEnabled() ? 0
                : togetherFeatures != 0 ? getShipOccluderList().size() : currentShipOccluders);
        shipInterface.setWorldFromShipSamplers(
            WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT, WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        shipInterface.setFloodGridValid(VsDynamicLight.isFloodGridValid(),
            getShipEmitterList().size() > 0, !VsDynamicLight.isWithoutFlood());
        shipInterface.setShipAoFaces(currentShipAoFaces);
        shipInterface.setSelfShipIndex(CURRENT_SELF_SHIP_INDEX.get());
    }

    public static void setupWorldShaderState(final GlProgram<ChunkShaderInterface> program) {
        final WorldThing wt = (WorldThing) program.getInterface();

        // Sodium hands the VSH `position = vertex - cameraExact`. We want `vertex - floor(camera)` so
        // that floor() at the fragment is stable as the camera's fractional part drifts through an
        // integer boundary. The VSH adds u_VsCameraFrac to convert; the FSH then does
        //   block = floor(v_CameraRelWorldPos) + u_VsRenderOrigin
        //         = floor(vertex - floor(camera)) + floor(camera) = floor(vertex).
        final net.minecraft.world.phys.Vec3 cameraPos =
            Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        final int ox = (int) Math.floor(cameraPos.x);
        final int oy = (int) Math.floor(cameraPos.y);
        final int oz = (int) Math.floor(cameraPos.z);
        wt.setRenderOrigin(ox, oy, oz);
        wt.setCameraFrac(
            (float) (cameraPos.x - ox),
            (float) (cameraPos.y - oy),
            (float) (cameraPos.z - oz));
        wt.setShipEmitters(SHIP_EMITTER_LIST_TEXTURE_UNIT, getShipEmitterList().size());
        wt.setShipOccluders(SHIP_OCCLUDER_LIST_TEXTURE_UNIT, getShipOccluderList().size());
        wt.setWorldFromShipSamplers(
            WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT, WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        wt.setFloodGridValid(VsDynamicLight.isFloodGridValid(), !VsDynamicLight.isWithoutFlood());
    }

    // --- Per-ship state handed to the begin() redirect ---------------------

    /** Stores transform for the next render() call on the current thread. */
    public static void pushTransform(final Matrix4f transform) {
        CURRENT_TRANSFORM.set(transform);
    }

    /** Retrieves and clears the stored transform for this thread. */
    public static Matrix4f popTransform() {
        final Matrix4f transform = CURRENT_TRANSFORM.get();
        CURRENT_TRANSFORM.remove();
        return transform;
    }

    public static void pushLocalToWorld(final Matrix4f m) {
        CURRENT_LOCAL_TO_WORLD.set(m);
    }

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

    public static void pushSelfShipIndex(final int index) {
        CURRENT_SELF_SHIP_INDEX.set(index);
    }

    public static void pushRenderOrigin(final int x, final int y, final int z) {
        CURRENT_RENDER_ORIGIN.set(new int[] {x, y, z});
    }

    public static boolean isRenderingShip() {
        return IS_RENDERING_SHIP.get();
    }

    /**
     * Set false for every ship except the last one in the per-pass loop, so the end() redirect can defer
     * teardown until the pass is actually done rendering ships — instead of tearing down and rebuilding
     * shader state between every consecutive ship. Defaults to true so the world pass's single,
     * non-batched render() call always tears down normally.
     */
    public static void setLastShipInBatch(final boolean isLast) {
        IS_LAST_SHIP_IN_BATCH.set(isLast);
    }

    public static boolean isLastShipInBatch() {
        return IS_LAST_SHIP_IN_BATCH.get();
    }

    // --- Chunk tracking ----------------------------------------------------

    public static void onChunkAdded(final ClientLevel level, final int x, final int z) {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() != VSRenderer.SODIUM) {
            return;
        }
        ChunkTrackerHolder.get(level).onChunkStatusAdded(x, z, ChunkStatus.FLAG_HAS_BLOCK_DATA);
        if (VSGameUtilsKt.getShipManagingPos(level, x, z) instanceof final ClientShip ship
            && ShipRendererKt.getUsesBatchedRenderer(ship)) {
            for (int sy = level.getMinSection(); sy < level.getMaxSection(); sy++) {
                ShipBatchRenderer.INSTANCE.markSectionDirty(ship.getId(), x, sy, z);
            }
        }
    }

    public static void onChunkRemoved(final ClientLevel level, final int x, final int z) {
        if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() != VSRenderer.SODIUM) {
            return;
        }
        ChunkTrackerHolder.get(level).onChunkStatusRemoved(x, z, ChunkStatus.FLAG_HAS_BLOCK_DATA);
    }

    /** 0.9's {@code compat.sodium.SodiumCompat#isSectionReadyOrOutOfView}, for seamless assembly. */
    public static boolean isSectionReadyOrOutOfView(final int x, final int y, final int z) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer == null) {
            return false;
        }
        return renderer.isSectionReady(x, y, z)
            || (((SodiumWorldRendererAccessor) renderer).vs$getRenderSectionManager() instanceof final RenderSectionManagerDuck duck
                && !duck.vs$isShipChunkVisible(x, y, z));
    }

    /** 0.9's {@code compat.sodium.SodiumCompat#hasWorldGeometry}, for seamless assembly. */
    public static boolean hasWorldGeometry(final int x, final int y, final int z) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        return renderer != null
            && ((SodiumWorldRendererAccessor) renderer).vs$getRenderSectionManager() instanceof final RenderSectionManagerDuck duck
            && duck.vs$hasWorldGeometry(x, y, z);
    }

    /** 0.9's {@code compat.sodium.SodiumCompat#hasCompiledShipGeometry}. */
    public static boolean hasCompiledShipGeometry(final ClientShip ship) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer == null || !(((SodiumWorldRendererAccessor) renderer).vs$getRenderSectionManager()
            instanceof final RenderSectionManagerDuck duck)) {
            return false;
        }
        final ShipRenderLists list = duck.vs$getShipRenderLists().get(ship);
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

    public static void markShipSectionCacheDirty(final ClientShip ship) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer == null) {
            return;
        }
        final RenderSectionManager manager = ((SodiumWorldRendererAccessor) renderer).vs$getRenderSectionManager();
        if (manager instanceof final RenderSectionManagerDuck duck) {
            duck.vs$invalidateShipSectionCache(ship);
        }
    }

    // --- Redundant-bind elision -------------------------------------------
    // Sodium calls DefaultChunkRenderer.render() once per ship (and once for the world pass), each of
    // which triggers begin() via the mixin. Within a single frame+pass, consecutive ships hitting the
    // same shader path don't need glUseProgram / renderPass.startDrawing() / texture-buffer rebinds
    // repeated — only the per-ship uniforms actually change ship-to-ship. This state tracks what's
    // already bound so the mixin and vsRenderLayer can skip redundant GL calls.

    private enum BoundPath { UNSET, SHIP, WORLD, VANILLA }

    private static BoundPath lastBoundPath = BoundPath.UNSET;
    private static TerrainRenderPass lastBoundPass = null;
    private static long lastBoundListsFrame = -1;
    private static long frameToken = 0;

    public static boolean needsShipProgramBind(final TerrainRenderPass pass) {
        return lastBoundPath != BoundPath.SHIP || lastBoundPass != pass;
    }

    public static void recordShipProgramBound(final TerrainRenderPass pass) {
        lastBoundPath = BoundPath.SHIP;
        lastBoundPass = pass;
    }

    public static boolean needsWorldProgramBind(final TerrainRenderPass pass) {
        return lastBoundPath != BoundPath.WORLD || lastBoundPass != pass;
    }

    public static void recordWorldProgramBound(final TerrainRenderPass pass) {
        lastBoundPath = BoundPath.WORLD;
        lastBoundPass = pass;
    }

    public static void recordVanillaBound(final TerrainRenderPass pass) {
        lastBoundPath = BoundPath.VANILLA;
        lastBoundPass = pass;
    }

    /**
     * True once per frame — the light/biome/emitter/occluder buffer textures are only re-populated once
     * per frame, so rebinding them per-ship or per-pass is pure waste.
     */
    public static boolean needsListRebind() {
        return lastBoundListsFrame != frameToken;
    }

    public static void recordListsBound() {
        lastBoundListsFrame = frameToken;
    }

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

    // --- Rendering ---------------------------------------------------------

    /** Whether {@link #renderShipsFirst} drew this frame's opaque ships already. */
    private static boolean shipsDrawnFirst;

    /**
     * Before the terrain's opaque layers: draws the ships' own, so that the terrain they hide is not shaded. Terrain near a
     * ship takes its AO, its shadow and its light, and is the dearest there is. Left to {@link #renderShips}, after the
     * terrain, where the order can matter to someone else: shader packs, Distant Horizons' fade, and overlay listeners.
     */
    public static void renderShipsFirst(final SodiumWorldRenderer renderer, final RenderSectionManager manager,
        final RenderType layer, final ChunkRenderMatrices matrices, final double x, final double y, final double z) {
        if (layer != RenderType.solid()) return;
        shipsDrawnFirst = false;
        if (ShipRenderConfig.shaderPackActive() || ShipRenderViews.hasOverlayListeners()
            || LoadedMods.getDistantHorizons()) return;
        advanceFrameToken();
        renderShipsForPass(renderer, manager, matrices, DefaultTerrainRenderPasses.SOLID, x, y, z);
        renderShipsForPass(renderer, manager, matrices, DefaultTerrainRenderPasses.CUTOUT, x, y, z);
        shipsDrawnFirst = true;
    }

    /**
     * Entry point from the {@code drawChunkLayer} tail. {@code renderer} is the sodium world renderer
     * whose private per-frame GPU state (uniform buffer, fog, translucency-sorting flag) the ship draws
     * have to reuse — none of it is reachable any other way in 0.9.
     */
    public static void renderShips(final SodiumWorldRenderer renderer, final RenderSectionManager manager,
        final RenderType renderLayer, final ChunkRenderMatrices matrices, final double x, final double y,
        final double z) {
        // Ship light is rebuilt before the frame, in MixinLevelRenderer, whichever renderer draws the ships.
        advanceFrameToken();

        if (renderLayer == RenderType.solid()) {
            if (!shipsDrawnFirst) {
                renderShipsForPass(renderer, manager, matrices, DefaultTerrainRenderPasses.SOLID, x, y, z);
                renderShipsForPass(renderer, manager, matrices, DefaultTerrainRenderPasses.CUTOUT, x, y, z);
            }
            shipsDrawnFirst = false;
        } else if (renderLayer == RenderType.translucent()) {
            renderShipsForPass(renderer, manager, matrices, DefaultTerrainRenderPasses.TRANSLUCENT, x, y, z);
        }

        renderBatchedShips(renderLayer, matrices, x, y, z);

        if (renderLayer == RenderType.solid() && ShipRenderViews.hasOverlayListeners()
            && !ShipRenderConfig.shaderPackActive()) {
            final PoseStack pose = new PoseStack();
            pose.last().pose().set(matrices.modelView());
            ShipRenderViews.recordNativeTerrain(pose, new Matrix4f(matrices.projection()), x, y, z,
                (target, ship, terrain) -> geometryMask(renderer, manager, target, ship, terrain));
        }
    }

    /** A ship's mask, for overlays: its visible sections once more, into the mask's own target. */
    private static ShipGeometryMask geometryMask(final SodiumWorldRenderer renderer, final RenderSectionManager manager,
        final ShipMaskTarget target, final ClientShip ship, final ShipMaskTerrain terrain) {
        final SodiumWorldRendererAccessor rendererAccess = (SodiumWorldRendererAccessor) renderer;
        final UniformBufferManager uniforms = rendererAccess.vs$getUniformBufferManager();
        final ShipRenderLists list = ((RenderSectionManagerDuck) manager).vs$getShipRenderLists().get(ship);
        // Around every piece of a split ship, not just the one its own box is about.
        final AABBdc box = ShipImage.bounds(Minecraft.getInstance().level, ship);
        if (uniforms == null || list == null || box == null) return null;
        final ChunkRenderMatrices matrices = new ChunkRenderMatrices(terrain.getProjection(), terrain.getModelView());
        final ShipMaterialStack materials = ShipRenderViews.materialsFor(ship);
        final DefaultChunkRenderer chunkRenderer = (DefaultChunkRenderer) manager.getChunkRenderer();
        return target.render(terrain, box, () -> {
            final boolean entered = enterManagedCode();
            forgetBoundState();
            try (ShipMaskBindings bindings = new ShipMaskBindings(true, true);
                CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
                final DrawScratch scratch = new DrawScratch();
                for (final TerrainRenderPass pass : DefaultTerrainRenderPasses.ALL) {
                    if (!hasRenderableGeometryForPass(list, pass)) continue;
                    maskMode = pass.isTranslucent() || (materials != null && materials.getBlended()) ? 2 : 1;
                    drawShipPass(chunkRenderer, uniforms, FogParameters.NONE, rendererAccess.vs$getUseTranslucencySorting(),
                        matrices, pass, terrain.getX(), terrain.getY(), terrain.getZ(), commandList, ship, list, materials,
                        VSGameConfig.CLIENT.getDynamicShipLighting() ? getLightStorage() : null,
                        VSGameConfig.CLIENT.getDynamicShipBiomeTinting() ? getBiomeStorage() : null, true, scratch);
                }
            } finally {
                maskMode = 0;
                forgetBoundState();
                // Whatever pass the world draws next writes its own matrices instead of taking the mask's.
                ((UniformBufferManagerAccessor) uniforms).vs$setHasUpdatedThisFrame(false);
                if (entered) RenderDevice.exitManagedCode();
            }
        });
    }

    /** Switches Sodium's device on if nobody has. Whoever gets true switches it off again: that is not counted. */
    private static boolean enterManagedCode() {
        final boolean enter = !((org.valkyrienskies.mod.mixin.mod_compat.sodium09.GLRenderDeviceAccessor)
            RenderDevice.INSTANCE).vs$isActive();
        if (enter) RenderDevice.enterManagedCode();
        return enter;
    }

    public static void renderBatchedShips(final RenderType renderLayer, final ChunkRenderMatrices matrices,
        final double x, final double y, final double z) {
        if (LoadedMods.getIris() && IrisCompat.isIrisShaderActive()) {
            return;
        }
        final PoseStack poseStack = new PoseStack();
        poseStack.last().pose().set(new Matrix4f(matrices.modelView()));
        final Matrix4f projection = new Matrix4f(matrices.projection());

        if (renderLayer == RenderType.solid()) {
            ShipBatchRenderer.INSTANCE.beginFrame(Minecraft.getInstance().level);
            for (final RenderType layer : ShipSectionMesh.CHUNK_LAYERS) {
                if (layer == RenderType.translucent()) {
                    continue;
                }
                ShipBatchRenderer.INSTANCE.drawLayer(layer, poseStack, x, y, z, projection, null);
            }
        } else if (renderLayer == RenderType.translucent()) {
            ShipBatchRenderer.INSTANCE.drawLayer(RenderType.translucent(), poseStack, x, y, z, projection, null);
        }
    }

    private static void renderShipsForPass(final SodiumWorldRenderer renderer, final RenderSectionManager manager,
        final ChunkRenderMatrices matrices, final TerrainRenderPass pass, final double x, final double y,
        final double z) {
        try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
            vsRenderLayer(renderer, manager, matrices, pass, x, y, z, commandList);
        } finally {
            IS_RENDERING_SHIP.set(false);
            pushSelfShipIndex(-1);
        }
    }

    private static void vsRenderLayer(final SodiumWorldRenderer renderer, final RenderSectionManager manager,
        final ChunkRenderMatrices matrices, final TerrainRenderPass pass, final double x, final double y,
        final double z, final CommandList commandList) {

        VSGameEvents.INSTANCE.getShipsStartRenderingSodium().emit(
            new VSGameEvents.ShipStartRenderEventSodium(pass, matrices, x, y, z));

        final SodiumWorldRendererAccessor rendererAccess = (SodiumWorldRendererAccessor) renderer;
        final UniformBufferManager uniforms = rendererAccess.vs$getUniformBufferManager();
        if (uniforms == null) {
            return;
        }
        final FogParameters fog = rendererAccess.vs$getLastFogParameters();
        final boolean indexedRendering = rendererAccess.vs$getUseTranslucencySorting();

        final boolean dynamicLight = VSGameConfig.CLIENT.getDynamicShipLighting();
        final boolean dynamicBiome = VSGameConfig.CLIENT.getDynamicShipBiomeTinting();
        final VsShipLightStorage storage = dynamicLight ? getLightStorage() : null;
        final VsShipBiomeColorStorage biomeStorage = dynamicBiome ? getBiomeStorage() : null;

        final boolean materialsEnabled =
            ShipRenderViews.getMaterialTable() != null && !ShipRenderConfig.shaderPackActive();
        final ArrayList<PassShip> renderableShips = new ArrayList<>();
        boolean sort = false;
        for (final var entry : ((RenderSectionManagerDuck) manager).vs$getShipRenderLists().entrySet()) {
            final ClientShip ship = entry.getKey();
            if (!ShipRenderViews.shouldRenderShip(ship)) continue;
            final ShipMaterialStack materials = materialsEnabled ? ShipRenderViews.materialsFor(ship) : null;
            if (materials != null && materials.getBlended()) {
                // All of it goes in the translucent pass, whichever pass its geometry is of.
                if (pass != DefaultTerrainRenderPasses.TRANSLUCENT) continue;
                sort = true;
            } else if (!hasRenderableGeometryForPass(entry.getValue(), pass)) {
                continue;
            }
            renderableShips.add(new PassShip(ship, entry.getValue(), materials, materials == null
                && NativeShipPieces.pieces(Minecraft.getInstance().level, ship.getId()).isEmpty(),
                VSClientGameUtils.distanceToAabbSq(ship.getRenderAABB(), x, y, z)));
        }
        if (renderableShips.isEmpty()) {
            return;
        }
        if (sort) {
            renderableShips.sort((a, b) -> Double.compare(
                b.ship.getRenderTransform().getPosition().distanceSquared(x, y, z),
                a.ship.getRenderTransform().getPosition().distanceSquared(x, y, z)));
        } else if (pass.isTranslucent()) {
            // What blends goes over what is behind it.
            renderableShips.sort((a, b) -> Double.compare(b.distance, a.distance));
        } else {
            // Nearest first, so what a ship hides is not shaded before it: in a pile most faces are hidden, and those between
            // the ships are the ones with the most ship AO to work out.
            renderableShips.sort((a, b) -> Double.compare(a.distance, b.distance));
        }

        final DefaultChunkRenderer chunkRenderer = (DefaultChunkRenderer) manager.getChunkRenderer();
        // The world's matrices: written already unless this comes before its first layer.
        uniforms.update(commandList, matrices, fog);
        if (!pass.isTranslucent() && renderableShips.size() > 1 && !ShipRenderConfig.shaderPackActive()) {
            drawTogether(chunkRenderer, uniforms, fog, matrices, pass, x, y, z, commandList, renderableShips, storage,
                biomeStorage);
            if (renderableShips.isEmpty()) {
                return;
            }
        }
        final DrawScratch scratch = new DrawScratch();

        for (int i = 0; i < renderableShips.size(); i++) {
            final PassShip ship = renderableShips.get(i);
            // Ships drawn plainly share one begin and end of the pass. The others have a program of their own.
            final boolean last = i == renderableShips.size() - 1 || !ship.plain || !renderableShips.get(i + 1).plain;
            if (ship.materials != null && ship.materials.getBlended()) {
                for (final TerrainRenderPass source : DefaultTerrainRenderPasses.ALL) {
                    if (source == pass || !hasRenderableGeometryForPass(ship.list, source)) continue;
                    drawShipPass(chunkRenderer, uniforms, fog, indexedRendering, matrices, source, x, y, z, commandList,
                        ship.ship, ship.list, ship.materials, storage, biomeStorage, true, scratch);
                }
                if (!hasRenderableGeometryForPass(ship.list, pass)) continue;
            }
            drawShipPass(chunkRenderer, uniforms, fog, indexedRendering, matrices, pass, x, y, z, commandList,
                ship.ship, ship.list, ship.materials, storage, biomeStorage, last, scratch);
        }

        // Put the world's matrices back so the remaining passes of this frame — which call
        // UniformBufferManager#update but are latched out of it — don't render with the last ship's
        // model-view.
        writeGlobalUniforms(uniforms, commandList, matrices, fog);
    }

    /** A ship of one pass. Plain: drawn whole, with nothing but the ship program's own uniforms. */
    private record PassShip(ClientShip ship, ShipRenderLists list, ShipMaterialStack materials, boolean plain,
        double distance) {
    }

    /**
     * Draws the ships that can be with one call ({@link ShipIndirectDraw}) and takes them off the list. Those are the ones
     * drawn whole, with the plain ship program and the pass's fog; none while something listens for each ship's draw,
     * which then has to be a draw of its own. Not for the translucent pass, whose quads are sorted, with indices per ship.
     */
    private static void drawTogether(final DefaultChunkRenderer chunkRenderer, final UniformBufferManager uniforms,
        final FogParameters fog, final ChunkRenderMatrices matrices, final TerrainRenderPass pass, final double x,
        final double y, final double z, final CommandList commandList, final List<PassShip> ships,
        final VsShipLightStorage storage, final VsShipBiomeColorStorage biomeStorage) {
        if (!VsShipDrawList.isAvailable() || !anyShipShaderFeatureEnabled()
            || VSGameConfig.CLIENT.getDebugFloodPaint() >= 3
            || VSGameEvents.INSTANCE.getRenderShipSodium().getHasListeners()
            || VSGameEvents.INSTANCE.getPostRenderShipSodium().getHasListeners()) return;
        final int originX = (int) Math.floor(x), originY = (int) Math.floor(y), originZ = (int) Math.floor(z);
        final boolean lighting = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        final Vector3d camera = new Vector3d();
        final Matrix4d toCameraRel = new Matrix4d();
        ShipIndirectDraw.begin();
        for (final Iterator<PassShip> it = ships.iterator(); it.hasNext();) {
            final PassShip ship = it.next();
            final ShipTransform transform = ship.ship.getRenderTransform();
            if (transform.getShipToWorldScaling().x() != 1.0 || !ship.plain) continue;
            transform.getWorldToShip().transformPosition(camera.set(x, y, z));
            // As drawShip's localToCameraRel: ship space around the camera to the world around the camera's block.
            toCameraRel.identity().translate(-originX, -originY, -originZ).mul(transform.getShipToWorld()).translate(camera);
            int index = -1;
            int faces = 0;
            if (lighting) {
                index = getShipOccluderList().indexOfShip(ship.ship.getId());
                faces = getShipOccluderList().facesShaded(ship.ship, index);
            }
            ShipIndirectDraw.ship(toCameraRel, index, faces);
            ShipIndirectDraw.add(ship.list, pass, new CameraTransform(camera.x, camera.y, camera.z));
            it.remove();
        }
        final ShaderChunkRendererAccessor accessor = (ShaderChunkRendererAccessor) chunkRenderer;
        final ChunkShaderOptions options = new ChunkShaderOptions(ChunkFogMode.SMOOTH, pass, accessor.getVertexType());
        ShipIndirectDraw.upload(commandList, accessor.getVertexType().getVertexFormat());
        bindLists(storage, biomeStorage);
        pushRenderOrigin(originX, originY, originZ);
        boolean drew = false;
        try {
            // The sides no ship is in front of go first: they are the outside of a pile, and hide most of the sides that are
            // shaded, which cost the most to draw.
            for (int list = VsShipDrawList.PLAIN; list >= VsShipDrawList.SHADED; list--) {
                if (ShipIndirectDraw.isEmpty(list)) continue;
                togetherFeatures = list == VsShipDrawList.SHADED ? FEATURE_INDIRECT : FEATURE_INDIRECT | FEATURE_NO_SHIP_AO;
                final GlProgram<ChunkShaderInterface> program = getOrCreateShipProgram(options);
                accessor.setActiveProgram(program);
                if (!drew) pass.startDrawing();
                drew = true;
                program.bind();
                program.getInterface().setupState(pass, fog, uniforms.getUniformBuffer(),
                    uniforms.getSectionTimeInfoTexture(commandList));
                setupShipShaderState(program, null);
                ((ShipThing) program.getInterface()).setPassRegion(program.handle(), (float) (originX - x),
                    (float) (originY - y), (float) (originZ - z));
                ShipIndirectDraw.draw(commandList, list);
            }
        } finally {
            togetherFeatures = 0;
            if (drew) {
                accessor.invokeEnd(pass);
                programEnded();
            }
        }
    }

    /**
     * Binds what the ship programs' samplers read, unless another draw of this layer has. The same set as
     * MixinDefaultChunkRenderer's branches: they share recordListsBound() state, so whichever runs first is the only one that
     * binds, and anything missing here would be left unbound for both.
     */
    private static void bindLists(final VsShipLightStorage storage, final VsShipBiomeColorStorage biomeStorage) {
        if (!needsListRebind()) return;
        if (storage != null) {
            storage.bind(LIGHT_SECTIONS_TEXTURE_UNIT, LIGHT_LUT_TEXTURE_UNIT);
        }
        if (biomeStorage != null) {
            biomeStorage.bind(BIOME_SECTIONS_TEXTURE_UNIT, BIOME_LUT_TEXTURE_UNIT);
        }
        if (VSGameConfig.CLIENT.getDynamicShipToWorldLighting()) {
            getShipEmitterList().bind(SHIP_EMITTER_LIST_TEXTURE_UNIT);
            getShipOccluderList().bind(SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
            getWorldFromShipStorage().bind(WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT, WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
        }
        recordListsBound();
    }

    /** One ship's geometry of one pass, once for each place it shows up in: a ship going through a portal has several. */
    private static void drawShipPass(final DefaultChunkRenderer chunkRenderer, final UniformBufferManager uniforms,
        final FogParameters fog, final boolean indexedRendering, final ChunkRenderMatrices matrices,
        final TerrainRenderPass pass, final double x, final double y, final double z, final CommandList commandList,
        final ClientShip ship, final ShipRenderLists renderList, final ShipMaterialStack materials,
        final VsShipLightStorage storage, final VsShipBiomeColorStorage biomeStorage, final boolean lastInBatch,
        final DrawScratch scratch) {
        final List<ShipPhysicalPiece> pieces =
            NativeShipPieces.pieces(Minecraft.getInstance().level, ship.getId());
        for (int i = 0; i < Math.max(1, pieces.size()); i++) {
            final ShipPhysicalPiece piece = pieces.isEmpty() ? null : ShipPieceRenderFrames.rendered(pieces.get(i));
            if (piece != null && !ShipRenderViews.isWithinShipRenderDistance(piece.getWorldBounds(), x, y, z)) continue;
            drawShip(chunkRenderer, uniforms, fog, indexedRendering, matrices, pass, x, y, z, commandList, ship,
                renderList, materials, storage, biomeStorage, lastInBatch, piece, i, scratch);
        }
    }

    /** Matrices reused across the ships of one pass, so drawing a ship allocates nothing of its own. */
    private static final class DrawScratch {
        final Vector3d cameraWorld = new Vector3d();
        final Vector3d cameraShipSpace = new Vector3d();
        final Matrix4d newModelView = new Matrix4d();
        final Matrix4d localToCameraRel = new Matrix4d();
        final Matrix4f modelView = new Matrix4f();
        final Matrix4f transform = new Matrix4f();
        final Matrix4f localToWorld = new Matrix4f();
    }

    /**
     * One ship through the ship program, from a camera at (x, y, z) in world coordinates. The world pass
     * calls this for each visible ship; a ship portrait calls it with its own list and camera.
     *
     * @param piece the piece of a split ship to draw, or null for all of it where its transform puts it
     */
    private static void drawShip(final DefaultChunkRenderer chunkRenderer, final UniformBufferManager uniforms,
        final FogParameters fog, final boolean indexedRendering, final ChunkRenderMatrices matrices,
        final TerrainRenderPass pass, final double x, final double y, final double z, final CommandList commandList,
        final ClientShip ship, final ShipRenderLists renderList, final ShipMaterialStack materials,
        final VsShipLightStorage storage, final VsShipBiomeColorStorage biomeStorage, final boolean lastInBatch,
        final ShipPhysicalPiece piece, final int pieceIndex, final DrawScratch scratch) {
        if (maskMode == 0) {
            VSGameEvents.INSTANCE.getRenderShipSodium()
                .emit(new ShipRenderEventSodium(pass, matrices, x, y, z, ship, renderList));
        }
        final ShipTransform shipTransform = ship.getRenderTransform();

        final float distanceScaling = 1 / (float) shipTransform.getShipToWorldScaling().x();
        final float initialFogStart = RenderSystem.getShaderFogStart();
        final float initialFogEnd = RenderSystem.getShaderFogEnd();

        if (distanceScaling != 1f) {
            RenderSystem.setShaderFogStart(initialFogStart * distanceScaling);
            RenderSystem.setShaderFogEnd(initialFogEnd * distanceScaling);
        }

        scratch.cameraWorld.set(x, y, z);
        (piece == null ? shipTransform.getWorldToShip() : piece.getWorldToShip())
            .transformPosition(scratch.cameraWorld, scratch.cameraShipSpace);
        final Matrix4dc shipToWorld = piece == null ? shipTransform.getShipToWorld() : piece.getShipToWorld();
        scratch.newModelView
            .set(matrices.modelView())
            .translate(-x, -y, -z)
            .mul(shipToWorld)
            .translate(scratch.cameraShipSpace);
        scratch.modelView.set(scratch.newModelView);

        // Build a precision-friendly matrix that maps a sodium-chunk-local vertex pos to
        // (worldPos - renderOrigin), where renderOrigin is the integer camera world block position.
        // Combined with the ivec3 renderOrigin uniform, the shader can reconstruct an exact world
        // block pos for the flywheel-style light fetch.
        //
        // We want `M * p = worldPos - origin = S*(p + cameraShipSpace) - origin`. To stay
        // precision-friendly when origin can be ~30M, we build:
        //   T(camera-origin) * T(-camera) * S * T(cameraShipSpace) = T(-origin) * S * T(cameraShipSpace)
        // where the FINAL translation column equals (cameraWorld - origin) ~= frac and is therefore
        // safe to truncate to float.
        final int originX = (int) Math.floor(x);
        final int originY = (int) Math.floor(y);
        final int originZ = (int) Math.floor(z);
        scratch.localToCameraRel
            .identity()
            .translate(-originX, -originY, -originZ)
            .mul(shipToWorld)
            .translate(scratch.cameraShipSpace);

        final ChunkRenderMatrices shipMatrices =
            new ChunkRenderMatrices(matrices.projection(), new Matrix4f(scratch.modelView));

        // Stash uniforms for the mixin's redirected begin() to consume.
        scratch.transform.set(shipToWorld);
        pushTransform(scratch.transform);
        scratch.localToWorld.set(scratch.localToCameraRel);
        pushLocalToWorld(scratch.localToWorld);
        pushRenderOrigin(originX, originY, originZ);
        if (VSGameConfig.CLIENT.isShipToWorldLightingEnabled()) pushShipOccluders(ship, piece == null ? -1 : pieceIndex);
        else pushSelfShipIndex(-1);
        IS_RENDERING_SHIP.set(true);

        // The same GL buffer textures for every ship, so only once per layer.
        bindLists(storage, biomeStorage);

        setLastShipInBatch(lastInBatch);

        // The globals block is written once per frame for the world's matrices; each ship needs its
        // own model-view in there, so clear the latch and rewrite it.
        writeGlobalUniforms(uniforms, commandList, shipMatrices, fog);

        // Drop any draw-command batches the world pass (or the previous ship) left cached on these
        // regions — the cache is keyed by region and pass only.
        renderList.invalidateCachedBatches(pass);

        final boolean blended = maskMode == 0 && materials != null && materials.getBlended();
        final boolean depthWrite = blended && GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        currentPiece = piece;
        if (piece != null) pieceCamera.set(x, y, z);
        currentMaterials = materials;
        if (materials != null) {
            materialOrigin.set(scratch.cameraShipSpace).sub(
                ship.getChunkClaim().getXStart() << 4, 0, ship.getChunkClaim().getZStart() << 4);
        }
        try {
            chunkRenderer.render(shipMatrices, commandList, renderList, pass,
                new CameraTransform(scratch.cameraShipSpace.x(), scratch.cameraShipSpace.y(),
                    scratch.cameraShipSpace.z()),
                fog, indexedRendering,
                uniforms.getUniformBuffer(), uniforms.getSectionTimeInfoTexture(commandList));
        } finally {
            renderList.invalidateCachedBatches(pass);
            currentPiece = null;
            NativeShipPieces.restore(previousPlaneTexture);
            previousPlaneTexture = -1;
            currentMaterials = null;
            ShipMaterialUniforms.restoreTable(previousMaterialTexture, ShipMaterialUniforms.TERRAIN_TEXTURE_UNIT);
            previousMaterialTexture = -1;
            if (blended) RenderSystem.depthMask(depthWrite);
            IS_RENDERING_SHIP.set(false);
            pushSelfShipIndex(-1);
            setLastShipInBatch(true);

            if (distanceScaling != 1f) {
                RenderSystem.setShaderFogStart(initialFogStart);
                RenderSystem.setShaderFogEnd(initialFogEnd);
            }
        }

        if (maskMode == 0) {
            VSGameEvents.INSTANCE.getPostRenderShipSodium()
                .emit(new ShipRenderEventSodium(pass, matrices, x, y, z, ship, renderList));
        }
    }

    /** Lightmap a portrait draws with in place of the world's, or -1; see {@link #renderShipPortrait}. */
    private static int portraitLightmap = -1;
    /** Set while {@link #renderShipPortrait} draws; the begin() redirect then always takes the VS ship program. */
    private static boolean renderingPortrait;

    public static boolean isRenderingPortrait() {
        return renderingPortrait;
    }

    /**
     * Called by the begin() redirect just before the program's setupState binds slot 2 as the lightmap: by
     * then the pass's own setup has put the world lightmap there, so this is where a full-bright portrait
     * swaps in its own.
     */
    public static void applyPortraitLightmap() {
        if (portraitLightmap >= 0) RenderSystem.setShaderTexture(2, portraitLightmap);
    }

    /**
     * Forget what the bind elision believes is bound, without starting a new frame. A portrait draws
     * outside the frame's pass sequence, so neither it nor the pass after it may trust that state.
     */
    private static void forgetBoundState() {
        lastBoundPath = BoundPath.UNSET;
        lastBoundPass = null;
        lastBoundListsFrame = frameToken - 1;
    }

    /**
     * Draws one ship, whole and unculled, through {@link #drawShip}, from a camera given in world coordinates.
     * Used by ship portraits, which move their shipyard camera into the world before calling this.
     *
     * <p>The differences from the world pass: the section list is built for the call (every section of the
     * ship, not the frame's frustum-culled one), there is no fog, and it runs in its own managed-code bracket
     * because it is outside Sodium's chunk pass. The globals block is left unlatched afterwards, so whatever
     * pass the world draws next rewrites its own matrices instead of inheriting the portrait's.
     *
     * @param lightmapOverride a texture to use as the lightmap in place of the world's, or -1
     * @return whether any pass had geometry to draw
     */
    public static boolean renderShipPortrait(final ClientShip ship, final Matrix4f projection,
        final Matrix4f modelView, final double x, final double y, final double z, final boolean opaqueOnly,
        final int lightmapOverride) {
        final SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer == null) return false;
        final SodiumWorldRendererAccessor rendererAccess = (SodiumWorldRendererAccessor) renderer;
        final RenderSectionManager manager = rendererAccess.vs$getRenderSectionManager();
        final UniformBufferManager uniforms = rendererAccess.vs$getUniformBufferManager();
        if (manager == null || uniforms == null) return false;
        final ShipRenderLists list = ((RenderSectionManagerDuck) manager).vs$createShipPortraitLists(ship);
        if (list == null || list.isEmpty()) return false;

        final VsShipLightStorage storage = VSGameConfig.CLIENT.getDynamicShipLighting() ? getLightStorage() : null;
        final VsShipBiomeColorStorage biomeStorage =
            VSGameConfig.CLIENT.getDynamicShipBiomeTinting() ? getBiomeStorage() : null;
        final ChunkRenderMatrices matrices = new ChunkRenderMatrices(projection, modelView);
        final DefaultChunkRenderer chunkRenderer = (DefaultChunkRenderer) manager.getChunkRenderer();

        // Materials as the world pass picks them. A blended stack is drawn in the translucent pass, which an
        // opaque-only portrait never reaches, so that one goes without.
        final ShipMaterialStack materials = !opaqueOnly && ShipRenderViews.getMaterialTable() != null
            && !ShipRenderConfig.shaderPackActive() ? ShipRenderViews.materialsFor(ship) : null;

        final boolean entered = enterManagedCode();
        final int atlas = RenderSystem.getShaderTexture(0);
        final int lightmap = RenderSystem.getShaderTexture(2);
        forgetBoundState();
        portraitLightmap = lightmapOverride;
        renderingPortrait = true;
        boolean drew = false;
        try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
            RenderSystem.setShaderTexture(0, net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
            RenderSystem.setShaderTexture(2, ((org.valkyrienskies.mod.mixin.accessors.client.render.LightTextureAccessor)
                Minecraft.getInstance().gameRenderer.lightTexture()).vs$getLightTexture().getId());
            final DrawScratch scratch = new DrawScratch();
            for (final TerrainRenderPass pass : DefaultTerrainRenderPasses.ALL) {
                if (opaqueOnly && pass.isTranslucent()) continue;
                if (!hasRenderableGeometryForPass(list, pass)) continue;
                drawShip(chunkRenderer, uniforms, FogParameters.NONE, rendererAccess.vs$getUseTranslucencySorting(),
                    matrices, pass, x, y, z, commandList, ship, list, materials, storage, biomeStorage, true, null, -1,
                    scratch);
                drew = true;
            }
        } finally {
            IS_RENDERING_SHIP.set(false);
            pushSelfShipIndex(-1);
            portraitLightmap = -1;
            renderingPortrait = false;
            forgetBoundState();
            ((UniformBufferManagerAccessor) uniforms).vs$setHasUpdatedThisFrame(false);
            RenderSystem.setShaderTexture(0, atlas);
            RenderSystem.setShaderTexture(2, lightmap);
            if (entered) RenderDevice.exitManagedCode();
        }
        return drew;
    }

    private static void writeGlobalUniforms(final UniformBufferManager uniforms, final CommandList commandList,
        final ChunkRenderMatrices matrices, final FogParameters fog) {
        ((UniformBufferManagerAccessor) uniforms).vs$setHasUpdatedThisFrame(false);
        uniforms.update(commandList, matrices, fog);
    }

    private static boolean hasRenderableGeometryForPass(final ShipRenderLists renderList,
        final TerrainRenderPass pass) {
        final Iterator<ChunkRenderList> iterator = renderList.iterator(pass.isTranslucent());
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

            final ByteIterator sections = chunkRenderList.sectionsWithGeometryIterator(pass.isTranslucent());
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
}
