package org.valkyrienskies.mod.mixin.mod_compat.vanilla_renderer;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import java.util.ArrayList;
import java.util.ListIterator;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelRenderer.RenderChunkInfo;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4d;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.mod.common.render.NativeShipPieces;
import org.valkyrienskies.mod.common.render.batched.ShipPieceRenderFrames;
import org.lwjgl.opengl.GL11;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.core.util.datastructures.BlockPos2ByteOpenHashMap;
import org.valkyrienskies.mod.common.assembly.SeamlessChunksManager;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.VSRenderTypes;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.render.ShipSectionCache;
import org.valkyrienskies.mod.common.render.ShipSectionCandidate;
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer;
import org.valkyrienskies.mod.common.render.batched.VanillaShipMask;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.client.render.ShipMaterialStack;
import org.valkyrienskies.mod.common.render.batched.ShipMaterialUniforms;
import org.valkyrienskies.mod.common.render.light.VsShipWorldLightRenderContext;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.LoadedMods.FlywheelVersion;
import org.valkyrienskies.mod.compat.VSRenderer;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;
import org.valkyrienskies.mod.mixinducks.client.render.IVSViewAreaMethods;
import org.valkyrienskies.mod.mixin.accessors.client.render.LightTextureAccessor;
import org.valkyrienskies.mod.mixin.accessors.client.render.ViewAreaAccessor;
import org.valkyrienskies.mod.mixin.mod_compat.optifine.RenderChunkInfoAccessorOptifine;
import org.valkyrienskies.mod.mixinducks.mod_compat.vanilla_renderer.LevelRendererDuck;
import org.valkyrienskies.mod.mixinducks.client.render.LevelRendererVanillaDuck;
import org.valkyrienskies.mod.mixinducks.client.render.NestedShipView;

@Mixin(value = LevelRenderer.class, priority = 999)
public abstract class MixinLevelRendererVanilla implements LevelRendererDuck, LevelRendererVanillaDuck, NestedShipView {
    @Unique
    private final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> shipRenderChunks = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> vs$shipSolidRenderChunks = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> vs$shipCutoutMippedRenderChunks = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> vs$shipCutoutRenderChunks = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> vs$shipTranslucentRenderChunks = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> vs$shipTripwireRenderChunks = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ClientShip, ShipSectionCache> vs$shipSectionCaches = new WeakHashMap<>();
    @Shadow
    private ClientLevel level;

    @Shadow
    @Final
    @Mutable
    private ObjectArrayList<RenderChunkInfo> renderChunksInFrustum;

    @Shadow
    private @Nullable ViewArea viewArea;
    @Shadow
    private ChunkRenderDispatcher chunkRenderDispatcher;
    @Shadow
    @Final
    private Minecraft minecraft;
    @Shadow
    @Final
    private AtomicBoolean needsFrustumUpdate;

    @Unique
    private BlockPos2ByteOpenHashMap vs$visibileShipChunks = new BlockPos2ByteOpenHashMap();
    @Unique
    private Long lastMountedShipId = null;
    @Unique
    private ShipTransform lastTransform = null;
    @Unique
    private boolean vs$shipChunkVisibilityDirty = true;
    @Unique
    private long vs$lastShipVisibilitySignature = Long.MIN_VALUE;
    @Unique
    private int vs$lastShipVisibilityCount = -1;
    @Unique
    private long vs$lastSetupShipVisibilitySignature = Long.MIN_VALUE;
    @Unique
    private int vs$lastSetupShipVisibilityCount = -1;
    @Unique
    private boolean vs$emittedShipsStartRenderingThisFrame = false;
    @Unique
    private boolean vs$didApplyFrustumThisFrame = false;
    @Unique
    private int vs$lastShipFrustumTailCount = 0;
    @Unique
    private boolean vs$renderableLayerCachesDirty = true;
    @Unique
    private long vs$lastCompiledChunkSignature = Long.MIN_VALUE;
    @Unique
    private int vs$lastCompiledChunkCount = -1;
    @Unique
    private int vs$shipSectionCacheGeneration = 1;
    // Most recent culling frustum, captured in postApplyFrustum, used for whole-ship culling of
    // BATCHED ships in the batched draw pass (redirectRenderChunkLayer has no frustum param).
    @Unique
    private Frustum vs$lastFrustum = null;
    @Unique
    private final WeakHashMap<ShaderInstance, LodCompat.ShipShaderUniforms> vs$lodShaderUniforms = new WeakHashMap<>();
    @Unique
    private final WeakHashMap<ShaderInstance, Integer> vs$disableShadeUniforms = new WeakHashMap<>();
    @Unique
    private final PoseStack vs$deferredPoseStack = new PoseStack();
    @Unique
    private double vs$deferredCamX, vs$deferredCamY, vs$deferredCamZ;
    @Unique
    private boolean vs$deferredPoseCaptured = false;
    @Unique
    private boolean vs$hasDeferredVanillaShips = false;
    @Unique
    private boolean vs$deferredVanillaShipsDrawn = false;
    @Unique
    private boolean vs$deferredLodDepthAvailable = false;
    @Unique
    private double vs$deferredLodNearClipSq = Double.POSITIVE_INFINITY;
    @Unique
    private double vs$deferredOverpaintSq = Double.POSITIVE_INFINITY;
    @Unique
    private final float[] vs$shipFog = new float[2];
    @Unique
    private boolean vs$shipFogFrameReady = false;
    @Unique
    private float vs$shipFogInputStart = Float.NaN;
    @Unique
    private float vs$shipFogInputEnd = Float.NaN;

    @Unique
    private void vs$resetLodFrameState() {
        this.vs$deferredPoseCaptured = false;
        this.vs$hasDeferredVanillaShips = false;
        this.vs$deferredVanillaShipsDrawn = false;
        this.vs$deferredLodDepthAvailable = false;
        this.vs$deferredLodNearClipSq = Double.POSITIVE_INFINITY;
        this.vs$deferredOverpaintSq = Double.POSITIVE_INFINITY;
        this.vs$shipFogFrameReady = false;
    }

    @Unique
    private static long vs$quantizeRenderCoord(final double value) {
        return Math.round(value * 256.0);
    }

    @Unique
    private long vs$shipVisibilitySignature(final ClientShip ship) {
        long sig = vs$boundsSignature(ship.getId(), ship.getRenderAABB());
        for (var piece : NativeShipPieces.pieces(level, ship.getId())) {
            sig = vs$boundsSignature(31L * sig + System.identityHashCode(piece), ShipPieceRenderFrames.rendered(piece).getWorldBounds());
        }
        return sig;
    }

    @Unique
    private static long vs$boundsSignature(long sig, final AABBdc renderAabb) {
        sig = 31L * sig + vs$quantizeRenderCoord(renderAabb.minX());
        sig = 31L * sig + vs$quantizeRenderCoord(renderAabb.minY());
        sig = 31L * sig + vs$quantizeRenderCoord(renderAabb.minZ());
        sig = 31L * sig + vs$quantizeRenderCoord(renderAabb.maxX());
        sig = 31L * sig + vs$quantizeRenderCoord(renderAabb.maxY());
        sig = 31L * sig + vs$quantizeRenderCoord(renderAabb.maxZ());
        return sig;
    }

    /**
     * Fix the distance to render chunks, so that MC doesn't think ship chunks are too far away
     */
    @Redirect(
        method = "compileChunks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/core/BlockPos;distSqr(Lnet/minecraft/core/Vec3i;)D"
        ),
        require = 0
    )
    private double includeShipChunksInNearChunks(final BlockPos b, final Vec3i v) {
        return VSGameUtilsKt.squaredDistanceBetweenInclShips(
            level, b.getX(), b.getY(), b.getZ(), v.getX(), v.getY(), v.getZ()
        );
    }

    /**
     * Force frustum update if the ship moves and the camera doesn't
     */
    @ModifyExpressionValue(
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/concurrent/atomic/AtomicBoolean;compareAndSet(ZZ)Z"
        ),
        method = "setupRender"
    )
    private boolean getNeedsFrustumUpdate(final boolean needsFrustumUpdate) {
        boolean shouldUpdateFrustum = needsFrustumUpdate;
        if (vs$updateSetupShipVisibilitySignature()) {
            this.vs$shipChunkVisibilityDirty = true;
            this.vs$renderableLayerCachesDirty = true;
            shouldUpdateFrustum = true;
        }

        // force frustum update if default behaviour says to OR if the player is mounted to a ship
        final Player player = this.minecraft.player;
        if (player == null || !(VSGameUtilsKt.getShipMountedTo(player) instanceof final ClientShip ship)) {
            this.lastMountedShipId = null;
            this.vs$shipChunkVisibilityDirty = shouldUpdateFrustum || this.vs$shipChunkVisibilityDirty;
            return shouldUpdateFrustum;
        }
        final ShipTransform transform = ship.getRenderTransform();
        if (this.lastMountedShipId == null || this.lastMountedShipId.longValue() != ship.getId() || this.lastTransform == null) {
            this.lastMountedShipId = ship.getId();
            this.lastTransform = transform;
            this.vs$shipChunkVisibilityDirty = true;
            return true;
        }
        final boolean needUpdate = this.lastTransform != transform && !this.lastTransform.getShipToWorld().equals(transform.getShipToWorld());
        this.lastTransform = transform;
        this.vs$shipChunkVisibilityDirty = needUpdate || shouldUpdateFrustum || this.vs$shipChunkVisibilityDirty;
        return needUpdate || shouldUpdateFrustum;
    }

    @Unique
    private boolean vs$updateSetupShipVisibilitySignature() {
        long signature = 0L;
        int count = 0;
        for (final ClientShip shipObject : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!ShipRendererKt.getUsesTerrainChunkRenderer(shipObject)) {
                continue;
            }
            count++;
            signature = 31L * signature + vs$shipVisibilitySignature(shipObject);
        }

        final boolean changed =
            count != this.vs$lastSetupShipVisibilityCount ||
                signature != this.vs$lastSetupShipVisibilitySignature;
        this.vs$lastSetupShipVisibilityCount = count;
        this.vs$lastSetupShipVisibilitySignature = signature;
        return changed;
    }

    @Override
    public void vs$setNeedsFrustumUpdate() {
        this.needsFrustumUpdate.set(true);
        this.vs$shipChunkVisibilityDirty = true;
        this.vs$renderableLayerCachesDirty = true;
    }

    @Override
    public void vs$setShipChunkVisibilityDirty() {
        this.vs$shipChunkVisibilityDirty = true;
        this.vs$renderableLayerCachesDirty = true;
        this.vs$shipSectionCacheGeneration++;
        needsFrustumUpdate.set(true);
    }

    /**
     * Add ship render chunks to [renderChunks]
     */
    @Inject(
        method = "applyFrustum",
        at = @At("RETURN")
    )
    private void postApplyFrustum(Frustum frustum, CallbackInfo ci){
        // Gradually pre-allocate render chunk GPU buffers so they're ready when ships load
        ((IVSViewAreaMethods) viewArea).vs$fillRenderChunkPool();
        // This mixin never gets called for IP dimensions, instead we'll call it manually
        vs$addShipVisibleChunks(frustum);
        this.vs$didApplyFrustumThisFrame = true;
    }

    @Inject(
        method = "renderLevel",
        at = @At("HEAD")
    )
    private void vs$resetShipRenderFrameState(final PoseStack poseStack, final float partialTick, final long finishNanoTime,
        final boolean renderBlockOutline, final Camera camera, final GameRenderer gameRenderer,
        final LightTexture lightTexture, final Matrix4f projectionMatrix, final CallbackInfo ci) {
        this.vs$emittedShipsStartRenderingThisFrame = false;
        this.vs$resetLodFrameState();
    }

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V",
            ordinal = 11
        )
    )
    private void vs$renderBatchedShipBlockEntities(final PoseStack poseStack, final float partialTick,
        final long finishNanoTime, final boolean renderBlockOutline, final Camera camera,
        final GameRenderer gameRenderer, final LightTexture lightTexture, final Matrix4f projectionMatrix,
        final CallbackInfo ci, @Local final MultiBufferSource.BufferSource bufferSource) {
        ShipBatchRenderer.INSTANCE.renderBlockEntities(level, poseStack, bufferSource, camera, partialTick);
    }

    @Inject(
        method = "setupRender",
        at = @At("HEAD")
    )
    private void vs$beginSetupRender(final Camera camera, final Frustum frustum, final boolean bl, final boolean bl2,
        final CallbackInfo ci) {
        this.vs$didApplyFrustumThisFrame = false;
        this.vs$lastFrustum = frustum;
    }

    /**
     * Process deferred ship chunk packets BEFORE vanilla's light updates so that
     * ship chunks are loaded and their light is computed before render chunks compile.
     */
    @Inject(
        method = "setupRender",
        at = @At("HEAD")
    )
    private void drainShipChunksBeforeLightUpdate(final Camera camera, final Frustum frustum, final boolean bl, final boolean bl2, final CallbackInfo ci) {
        final SeamlessChunksManager manager = SeamlessChunksManager.get();
        if (manager != null) {
            if (LoadedMods.getFlywheel() == FlywheelVersion.V1) {
                return;
            }
            manager.drainDeferredBatch();
            // Drain all queued light updates so the light engine has the latest data
            if (!level.isLightUpdateQueueEmpty()) {
                level.pollLightUpdates();
            }
        }
    }

    @Inject(method = "allChanged", at = @At("HEAD"))
    private void vs$freeBatchedBuffersOnAllChanged(final CallbackInfo ci) {
        ShipBatchRenderer.INSTANCE.freeAll();
        shipRenderChunks.clear();
        vs$shipSectionCaches.clear();
        vs$clearRenderableChunkCaches();
        vs$visibileShipChunks = new BlockPos2ByteOpenHashMap();
        vs$shipChunkVisibilityDirty = true;
        vs$renderableLayerCachesDirty = true;
        vs$lastCompiledChunkSignature = Long.MIN_VALUE;
        vs$lastCompiledChunkCount = -1;
        vs$lastShipFrustumTailCount = 0;
        vs$lastShipVisibilitySignature = Long.MIN_VALUE;
        vs$lastSetupShipVisibilitySignature = Long.MIN_VALUE;
        vs$lastFrustum = null;
        vs$lodShaderUniforms.clear();
        vs$disableShadeUniforms.clear();
        vs$resetLodFrameState();
        needsFrustumUpdate.set(true);
    }

    @SuppressWarnings("unused")
    @Unique
    private void vs$removeShipFrustumTail() {
        if (this.vs$lastShipFrustumTailCount <= 0) {
            return;
        }
        final int targetSize = Math.max(0, this.renderChunksInFrustum.size() - this.vs$lastShipFrustumTailCount);
        while (this.renderChunksInFrustum.size() > targetSize) {
            this.renderChunksInFrustum.remove(this.renderChunksInFrustum.size() - 1);
        }
        this.vs$lastShipFrustumTailCount = 0;
    }

    @Unique
    private int vs$appendShipRenderChunksToFrustumList() {
        final int[] appended = {0};
        shipRenderChunks.forEach((ship, chunks) -> {
            for (int i = 0; i < chunks.size(); i++) {
                renderChunksInFrustum.add(chunks.get(i));
                appended[0]++;
            }
        });
        return appended[0];
    }

    @Override
    public void vs$addShipVisibleChunks(final Frustum frustum) {
        long shipVisibilitySignature = 0L;
        int loadedShipCount = 0;
        for (final ClientShip shipObject : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!ShipRendererKt.getUsesTerrainChunkRenderer(shipObject)) {
                continue;
            }
            loadedShipCount++;
            shipVisibilitySignature = 31L * shipVisibilitySignature + vs$shipVisibilitySignature(shipObject);
        }

        if (!this.vs$shipChunkVisibilityDirty &&
            this.vs$lastShipVisibilityCount == loadedShipCount &&
            this.vs$lastShipVisibilitySignature == shipVisibilitySignature
        ) {
            this.vs$lastShipFrustumTailCount = this.vs$appendShipRenderChunksToFrustumList();
            return;
        }

        shipRenderChunks.forEach((ship, chunks) -> chunks.clear());
        vs$clearRenderableChunkCaches();
        this.vs$renderableLayerCachesDirty = true;
        vs$visibileShipChunks = new BlockPos2ByteOpenHashMap();
        this.vs$lastShipVisibilityCount = loadedShipCount;
        this.vs$lastShipVisibilitySignature = shipVisibilitySignature;
        this.vs$shipChunkVisibilityDirty = false;

        final IVSViewAreaMethods shipViewArea = (IVSViewAreaMethods) viewArea;
        final AABBd tempAABB = new AABBd();
        final AABBd imageBounds = new AABBd();
        final Predicate<AABBd> visible = box -> frustum.isVisible(VectorConversionsMCKt.toMinecraft(box));
        for (final ClientShip shipObject : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
            if (!ShipRendererKt.getUsesTerrainChunkRenderer(shipObject))
                continue;

            final var pieces = NativeShipPieces.pieces(level, shipObject.getId());
            if (pieces.isEmpty() && !frustum.isVisible(VectorConversionsMCKt.toMinecraft(shipObject.getRenderAABB()))) {
                continue;
            }

            final var shipToWorld = shipObject.getRenderTransform().getShipToWorld();

            for (final ShipSectionCandidate candidate : vs$getShipSectionCache(shipObject).sections) {
                final int x = candidate.x;
                final int y = candidate.y;
                final int z = candidate.z;
                // Don't add ship chunks more than once
                if (vs$visibileShipChunks.contains(x, y, z)) {
                    continue;
                }

                tempAABB.setMin((x << 4) - 6e-1, (y << 4) - 6e-1, (z << 4) - 6e-1);
                tempAABB.setMax((x << 4) + 15.6, (y << 4) + 15.6, (z << 4) + 15.6);
                if (pieces.isEmpty() ? !frustum.isVisible(VectorConversionsMCKt.toMinecraft(tempAABB.transform(shipToWorld)))
                    : !NativeShipPieces.sectionVisible(pieces, tempAABB, imageBounds, visible)) {
                    continue;
                }

                // Use direct ship render chunk lookup - bypasses getShipManagingPos
                ChunkRenderDispatcher.RenderChunk renderChunk = shipViewArea.vs$getShipRenderChunk(x, y, z);
                if (renderChunk == null) {
                    renderChunk = shipViewArea.vs$getOrCreateShipRenderChunk(x, y, z);
                }
                if (renderChunk != null) {
                    final LevelRenderer.RenderChunkInfo newChunkInfo;
                    if (ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.OPTIFINE) {
                        newChunkInfo =
                            RenderChunkInfoAccessorOptifine.vs$new(renderChunk, null, 0);
                    } else {
                        newChunkInfo =
                            RenderChunkInfoAccessor.vs$new(renderChunk, null, 0);
                    }
                    shipRenderChunks.computeIfAbsent(shipObject, k -> new ObjectArrayList<>()).add(newChunkInfo);
                    vs$visibileShipChunks.put(x, y, z, (byte) 1);
                }
            }
        }

        this.vs$lastShipFrustumTailCount = this.vs$appendShipRenderChunksToFrustumList();
    }

    @Unique
    private ShipSectionCache vs$getShipSectionCache(final ClientShip ship) {
        final long[] activeChunkSignature = {0L};
        final int[] activeChunkCount = {0};
        ship.getActiveChunksSet().forEach((x, z) -> {
            final long chunkKey = ChunkPos.asLong(x, z);
            activeChunkCount[0]++;
            activeChunkSignature[0] += chunkKey * 0x9E3779B97F4A7C15L;
            activeChunkSignature[0] ^= Long.rotateLeft(chunkKey, 32);
        });

        final ShipSectionCache cached = this.vs$shipSectionCaches.get(ship);
        if (
            cached != null
                && cached.activeChunkCount == activeChunkCount[0]
                && cached.activeChunkSignature == activeChunkSignature[0]
                && cached.dirtyGeneration == this.vs$shipSectionCacheGeneration
        ) {
            return cached;
        }

        final ArrayList<ShipSectionCandidate> sections = new ArrayList<>();
        ship.getActiveChunksSet().forEach((x, z) -> {
            final LevelChunk levelChunk = level.getChunk(x, z);
            for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
                final LevelChunkSection levelChunkSection = levelChunk.getSection(y - level.getMinSection());
                if (!levelChunkSection.hasOnlyAir()) {
                    sections.add(new ShipSectionCandidate(x, y, z));
                }
            }
        });

        final ShipSectionCache rebuilt = new ShipSectionCache(
            sections, activeChunkCount[0], activeChunkSignature[0], this.vs$shipSectionCacheGeneration);
        this.vs$shipSectionCaches.put(ship, rebuilt);
        return rebuilt;
    }

    @Override
    public boolean vs$hasWorldGeometry(final int x, final int y, final int z) {
        if (viewArea == null) return false;
        final BlockPos origin = new BlockPos(x << 4, y << 4, z << 4);
        final var chunk = ((ViewAreaAccessor) viewArea).callGetRenderChunkAt(origin);
        return chunk != null && origin.equals(chunk.getOrigin()) && !chunk.getCompiledChunk().hasNoRenderableLayers();
    }

    @Override
    public boolean vs$isShipChunkVisible(final int chunkX, final int sectionY, final int chunkZ) {
        return vs$visibileShipChunks.contains(chunkX, sectionY, chunkZ);
    }

    @WrapOperation(
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderChunkLayer(Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/PoseStack;DDDLorg/joml/Matrix4f;)V"
        ),
        method = "renderLevel"
    )
    private void redirectRenderChunkLayer(final LevelRenderer receiver,
        final RenderType renderType, final PoseStack poseStack, final double camX, final double camY, final double camZ,
        final Matrix4f matrix4f, final Operation<Void> renderChunkLayer) {

        if (!this.vs$emittedShipsStartRenderingThisFrame) {
            this.vs$emittedShipsStartRenderingThisFrame = true;
            VSGameEvents.INSTANCE.getShipsStartRendering().emit(new VSGameEvents.ShipStartRenderEvent(
                receiver, renderType, poseStack, camX, camY, camZ, matrix4f
            ));
            ShipBatchRenderer.INSTANCE.beginFrame(level);
        }

        VsShipWorldLightRenderContext.beginWorldTerrainLayer(camX, camY, camZ);
        try {
            renderChunkLayer.call(receiver, renderType, poseStack, camX, camY, camZ, matrix4f);
        } finally {
            VsShipWorldLightRenderContext.endWorldTerrainLayer();
        }

        ShipBatchRenderer.INSTANCE.drawLayer(renderType, poseStack, camX, camY, camZ, matrix4f,
            this.vs$lastFrustum);
        vs$prepareVanillaLodFrame(poseStack, camX, camY, camZ);

        if (renderType == RenderType.solid() && ShipRenderViews.hasOverlayListeners()) {
            ShipRenderViews.recordNativeTerrain(poseStack, matrix4f, camX, camY, camZ, (target, ship, terrain) -> {
                final var shader = VSRenderTypes.Companion.getShipTerrainMaskShader();
                final var sections = shipRenderChunks.get(ship);
                if (shader == null || sections == null || sections.isEmpty()) return null;
                return target.render(terrain, ship.getRenderAABB(), () -> VanillaShipMask.draw(shader, terrain, ship, sections));
            });
        }
        vs$drawVanillaShipLayer(receiver, renderType, poseStack, camX, camY, camZ, matrix4f, false);
    }

    @Unique
    private void vs$prepareVanillaLodFrame(final PoseStack poseStack, final double camX, final double camY,
        final double camZ) {
        if (this.vs$deferredPoseCaptured) {
            return;
        }
        this.vs$deferredPoseCaptured = true;
        this.vs$deferredPoseStack.last().pose().set(poseStack.last().pose());
        this.vs$deferredPoseStack.last().normal().set(poseStack.last().normal());
        this.vs$deferredCamX = camX;
        this.vs$deferredCamY = camY;
        this.vs$deferredCamZ = camZ;

        final boolean lodDepthAvailable = LodCompat.isDepthAvailableThisFrame();
        final float lodNearClip = lodDepthAvailable
            ? Math.max(0.0f, LodCompat.nearClipDistanceBlocks() - 2.0f)
            : Float.POSITIVE_INFINITY;
        this.vs$deferredLodDepthAvailable = lodDepthAvailable;
        this.vs$deferredLodNearClipSq = Float.isFinite(lodNearClip)
            ? (double) lodNearClip * lodNearClip
            : Double.POSITIVE_INFINITY;
        final float overpaint = LodCompat.overpaintDistanceBlocks();
        this.vs$deferredOverpaintSq = Float.isFinite(overpaint)
            ? (double) overpaint * overpaint
            : Double.POSITIVE_INFINITY;
    }

    @Unique
    private void vs$updateShipFog() {
        final float start = RenderSystem.getShaderFogStart();
        final float end = RenderSystem.getShaderFogEnd();
        if (this.vs$shipFogFrameReady && start == this.vs$shipFogInputStart && end == this.vs$shipFogInputEnd) {
            return;
        }
        this.vs$shipFogFrameReady = true;
        this.vs$shipFogInputStart = start;
        this.vs$shipFogInputEnd = end;
        this.vs$shipFog[0] = start;
        this.vs$shipFog[1] = end;
        LodCompat.adjustShipFog(this.vs$shipFog);
    }

    @Unique
    private void vs$drawVanillaShipLayer(final LevelRenderer receiver, final RenderType renderType,
        final PoseStack poseStack, final double camX, final double camY, final double camZ, final Matrix4f matrix4f,
        final boolean deferredPass) {
        vs$syncRenderableChunkCachesIfCompiledChanged();
        if (this.vs$renderableLayerCachesDirty) {
            vs$rebuildRenderableChunkCaches();
        }
        final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> renderableChunkMap =
            vs$getRenderableChunkMap(renderType);
        if (renderableChunkMap == null) return;
        final boolean materialPass = renderType != RenderType.tripwire() && ShipRenderViews.getMaterialTable() != null
            && VSRenderTypes.Companion.getShipMaterialShader() != null;
        final boolean translucent = renderType == RenderType.translucent();
        final var candidates = materialPass && translucent ? shipRenderChunks : renderableChunkMap;
        final ObjectArrayList<ClientShip> renderableShips = new ObjectArrayList<>();
        boolean sort = false;
        for (final ClientShip ship : candidates.keySet()) {
            if (!ShipRenderViews.shouldRenderShip(ship)) continue;
            final var materials = materialPass ? ShipRenderViews.materialsFor(ship) : null;
            if (materials != null && materials.getBlended()) {
                if (!translucent) continue;
                sort = true;
            } else if (!renderableChunkMap.containsKey(ship)) continue;
            renderableShips.add(ship);
        }
        if (sort) renderableShips.sort((a, b) -> Double.compare(
            b.getRenderTransform().getPosition().distanceSquared(camX, camY, camZ),
            a.getRenderTransform().getPosition().distanceSquared(camX, camY, camZ)));

        for (final ClientShip ship : renderableShips) {
            final var materials = materialPass ? ShipRenderViews.materialsFor(ship) : null;
            final var pieces = NativeShipPieces.pieces(level, ship.getId());
            for (int i = 0; i < Math.max(1, pieces.size()); i++) {
                final var piece = pieces.isEmpty() ? null : ShipPieceRenderFrames.rendered(pieces.get(i));
                if (piece != null && vs$lastFrustum != null && !vs$lastFrustum.isVisible(VectorConversionsMCKt.toMinecraft(piece.getWorldBounds()))) continue;
                final AABBdc worldAABB = piece == null ? ship.getRenderAABB() : piece.getWorldBounds();
                if (!ShipRenderViews.isWithinShipRenderDistance(worldAABB, camX, camY, camZ)) continue;
                final double farthestSq =
                    this.vs$deferredOverpaintSq != Double.POSITIVE_INFINITY || this.vs$deferredLodNearClipSq != Double.POSITIVE_INFINITY
                        ? VSClientGameUtils.farthestCornerDistanceSq(worldAABB, camX, camY, camZ)
                        : 0.0;
                final boolean deferred =
                    this.vs$deferredOverpaintSq != Double.POSITIVE_INFINITY && farthestSq > this.vs$deferredOverpaintSq;
                if (deferred && !deferredPass) {
                    this.vs$hasDeferredVanillaShips = true;
                    continue;
                }
                if (deferred != deferredPass) continue;
                final boolean lodOcclusion =
                    this.vs$deferredLodDepthAvailable && (deferred || farthestSq > this.vs$deferredLodNearClipSq);

                final Vector3dc camera = (piece == null ? ship.getRenderTransform().getWorldToShip() : piece.getWorldToShip()).transformPosition(new Vector3d(camX, camY, camZ));
                poseStack.pushPose();
                try {
                    if (piece == null) {
                        VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), poseStack, camera.x(), camera.y(), camera.z(), camX, camY, camZ);
                    } else {
                        var matrix = new Matrix4d().translation(-camX, -camY, -camZ).mul(piece.getShipToWorld()).translate(camera);
                        VectorConversionsMCKt.multiply(poseStack, matrix);
                    }
                    if (translucent && materials != null && materials.getBlended()) {
                        for (final RenderType source : RenderType.chunkBufferLayers()) {
                            if (source == RenderType.tripwire() || source == renderType) continue;
                            vs$drawShipSections(receiver, ship, source, renderType, materials, piece, camera, poseStack, matrix4f, camX, camY, camZ, lodOcclusion);
                        }
                    }
                    vs$drawShipSections(receiver, ship, renderType, renderType, materials, piece, camera, poseStack, matrix4f, camX, camY, camZ, lodOcclusion);
                } finally {
                    poseStack.popPose();
                }
            }
        }
    }

    @Unique
    private void vs$drawShipSections(final LevelRenderer receiver, final ClientShip ship, final RenderType source,
        final RenderType pass, final ShipMaterialStack materials, final ShipPhysicalPiece piece, final Vector3dc camera, final PoseStack poseStack,
        final Matrix4f projection, final double camX, final double camY, final double camZ, final boolean lodOcclusion) {
        final var chunks = vs$getRenderableChunkMap(source).get(ship);
        if (chunks == null || chunks.isEmpty()) return;
        final var event = new VSGameEvents.ShipRenderEvent(receiver, source, poseStack, camX, camY, camZ, projection, ship, chunks);
        VSGameEvents.INSTANCE.getRenderShip().emit(event);
        RenderSystem.setShaderTexture(2, 0);
        renderChunkLayer(source, pass, materials, ship, poseStack, camera.x(), camera.y(), camera.z(), projection, chunks, piece, camX, camY, camZ, lodOcclusion);
        VSGameEvents.INSTANCE.getPostRenderShip().emit(event);
    }

    /** Lightmap a portrait draws with in place of the world's, or -1; see {@link #vs$renderShipPortrait}. */
    @Unique
    private int vs$portraitLightmap = -1;

    @Override
    public boolean vs$renderShipPortrait(final ClientShip ship, final Matrix4f modelView, final Matrix4f projection,
        final double camX, final double camY, final double camZ, final boolean opaqueOnly, final int lightmapOverride) {
        RenderSystem.assertOnRenderThread();
        final IVSViewAreaMethods shipViewArea = (IVSViewAreaMethods) viewArea;
        if (shipViewArea == null) return false;

        // Every section of the ship, not the frame's list: that one is culled against the world camera, and a
        // portrait is usually of a ship the world camera is not looking at. Only compiled sections have
        // buffers to draw. A section the world never compiled — a ship it has never seen — is queued here the
        // way compileChunks queues a visible one, so the portrait fills in once the build lands.
        final RenderRegionCache regionCache = new RenderRegionCache();
        final ObjectArrayList<RenderChunkInfo> sections = new ObjectArrayList<>();
        for (final ShipSectionCandidate candidate : vs$getShipSectionCache(ship).sections) {
            final ChunkRenderDispatcher.RenderChunk renderChunk =
                shipViewArea.vs$getOrCreateShipRenderChunk(candidate.x, candidate.y, candidate.z);
            if (renderChunk == null) continue;
            if (renderChunk.isDirty() && this.chunkRenderDispatcher != null) {
                renderChunk.rebuildChunkAsync(this.chunkRenderDispatcher, regionCache);
                renderChunk.setNotDirty();
            }
            sections.add(ValkyrienCommonMixinConfigPlugin.getVSRenderer() == VSRenderer.OPTIFINE
                ? RenderChunkInfoAccessorOptifine.vs$new(renderChunk, null, 0)
                : RenderChunkInfoAccessor.vs$new(renderChunk, null, 0));
        }
        if (sections.isEmpty()) return false;

        // Materials as the world pass picks them. A blended stack is drawn in the translucent layer from every
        // source layer, which an opaque-only portrait never reaches, so that one goes without.
        final boolean materialPass = ShipRenderViews.getMaterialTable() != null
            && VSRenderTypes.Companion.getShipMaterialShader() != null;
        final ShipMaterialStack materials = materialPass && !opaqueOnly ? ShipRenderViews.materialsFor(ship) : null;
        final boolean blended = materials != null && materials.getBlended();

        // The same ship transform the world pass applies, from the caller's world-space camera.
        final Vector3dc camera = ship.getRenderTransform().getWorldToShip().transformPosition(new Vector3d(camX, camY, camZ));
        final PoseStack poseStack = new PoseStack();
        poseStack.last().pose().set(modelView);
        poseStack.last().normal().set(new Matrix3f(modelView).invert().transpose());
        VSClientGameUtils.transformRenderWithShip(ship.getRenderTransform(), poseStack,
            camera.x(), camera.y(), camera.z(), camX, camY, camZ);

        this.vs$portraitLightmap = lightmapOverride;
        // The ship fog is cached against the fog inputs; the portrait changes them, and the world must not
        // keep the portrait's values afterwards.
        this.vs$shipFogFrameReady = false;
        boolean drew = false;
        try {
            for (final RenderType layer : RenderType.chunkBufferLayers()) {
                if (opaqueOnly && layer == RenderType.translucent()) continue;
                if (blended) {
                    if (layer != RenderType.translucent()) continue;
                    for (final RenderType source : RenderType.chunkBufferLayers()) {
                        if (source == RenderType.tripwire()) continue;
                        drew |= vs$drawPortraitLayer(ship, source, layer, materials, sections, poseStack, camera,
                            projection, camX, camY, camZ);
                    }
                    continue;
                }
                drew |= vs$drawPortraitLayer(ship, layer, layer, materials, sections, poseStack, camera,
                    projection, camX, camY, camZ);
            }
        } finally {
            this.vs$portraitLightmap = -1;
            this.vs$shipFogFrameReady = false;
        }
        return drew;
    }

    @Unique
    private boolean vs$drawPortraitLayer(final ClientShip ship, final RenderType source, final RenderType pass,
        final ShipMaterialStack materials, final ObjectArrayList<RenderChunkInfo> sections, final PoseStack poseStack,
        final Vector3dc camera, final Matrix4f projection, final double camX, final double camY, final double camZ) {
        final ObjectArrayList<RenderChunkInfo> layerSections = new ObjectArrayList<>();
        for (final RenderChunkInfo info : sections) {
            final ChunkRenderDispatcher.RenderChunk renderChunk = ((RenderChunkInfoAccessor) info).getChunk();
            if (!renderChunk.getCompiledChunk().isEmpty(source)) layerSections.add(info);
        }
        if (layerSections.isEmpty()) return false;
        RenderSystem.setShaderTexture(2, 0);
        renderChunkLayer(source, pass, materials, ship, poseStack, camera.x(), camera.y(), camera.z(), projection,
            layerSections, null, camX, camY, camZ, false);
        return true;
    }

    @Unique
    private void vs$syncRenderableChunkCachesIfCompiledChanged() {
        if (this.vs$renderableLayerCachesDirty) {
            return;
        }
        long sig = 0L;
        int count = 0;
        for (final ObjectList<RenderChunkInfo> chunks : shipRenderChunks.values()) {
            for (int i = 0; i < chunks.size(); i++) {
                final ChunkRenderDispatcher.RenderChunk renderChunk =
                    ((RenderChunkInfoAccessor) chunks.get(i)).getChunk();
                sig = 31L * sig + System.identityHashCode(renderChunk.getCompiledChunk());
                count++;
            }
        }
        if (count != this.vs$lastCompiledChunkCount || sig != this.vs$lastCompiledChunkSignature) {
            this.vs$renderableLayerCachesDirty = true;
        }
    }

    @Unique
    private void vs$rebuildRenderableChunkCaches() {
        vs$clearRenderableChunkCaches();
        final long[] sig = {0L};
        final int[] count = {0};
        shipRenderChunks.forEach((ship, chunks) -> {
            for (int i = 0; i < chunks.size(); i++) {
                final RenderChunkInfo chunkInfo = chunks.get(i);
                final ChunkRenderDispatcher.RenderChunk renderChunk =
                    ((RenderChunkInfoAccessor) chunkInfo).getChunk();
                sig[0] = 31L * sig[0] + System.identityHashCode(renderChunk.getCompiledChunk());
                count[0]++;
                vs$appendToLayerCaches(ship, chunkInfo, renderChunk);
            }
        });
        this.vs$lastCompiledChunkSignature = sig[0];
        this.vs$lastCompiledChunkCount = count[0];
        this.vs$renderableLayerCachesDirty = false;
    }

    @Unique
    private void vs$clearRenderableChunkCaches() {
        vs$shipSolidRenderChunks.clear();
        vs$shipCutoutMippedRenderChunks.clear();
        vs$shipCutoutRenderChunks.clear();
        vs$shipTranslucentRenderChunks.clear();
        vs$shipTripwireRenderChunks.clear();
    }

    @Unique
    private void vs$appendToLayerCaches(final ClientShip ship, final RenderChunkInfo chunkInfo,
        final ChunkRenderDispatcher.RenderChunk renderChunk) {
        vs$appendToLayerCache(ship, chunkInfo, renderChunk, RenderType.solid(), vs$shipSolidRenderChunks);
        vs$appendToLayerCache(ship, chunkInfo, renderChunk, RenderType.cutoutMipped(), vs$shipCutoutMippedRenderChunks);
        vs$appendToLayerCache(ship, chunkInfo, renderChunk, RenderType.cutout(), vs$shipCutoutRenderChunks);
        vs$appendToLayerCache(ship, chunkInfo, renderChunk, RenderType.translucent(), vs$shipTranslucentRenderChunks);
        vs$appendToLayerCache(ship, chunkInfo, renderChunk, RenderType.tripwire(), vs$shipTripwireRenderChunks);
    }

    @Unique
    private void vs$appendToLayerCache(final ClientShip ship, final RenderChunkInfo chunkInfo,
        final ChunkRenderDispatcher.RenderChunk renderChunk, final RenderType renderType,
        final WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> cache) {
        if (!renderChunk.getCompiledChunk().isEmpty(renderType)) {
            cache.computeIfAbsent(ship, k -> new ObjectArrayList<>()).add(chunkInfo);
        }
    }

    @Unique
    private WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> vs$getRenderableChunkMap(final RenderType renderType) {
        if (renderType == RenderType.solid()) return vs$shipSolidRenderChunks;
        if (renderType == RenderType.cutoutMipped()) return vs$shipCutoutMippedRenderChunks;
        if (renderType == RenderType.cutout()) return vs$shipCutoutRenderChunks;
        if (renderType == RenderType.translucent()) return vs$shipTranslucentRenderChunks;
        if (renderType == RenderType.tripwire()) return vs$shipTripwireRenderChunks;
        return null;
    }

    @Unique
    private void renderChunkLayer(final RenderType renderType, final RenderType pass, final ShipMaterialStack materials,
        final ClientShip ship, final PoseStack poseStack, final double d,
        final double e, final double f,
        final Matrix4f matrix4f, final ObjectList<RenderChunkInfo> chunksToRender, final ShipPhysicalPiece piece,
        final double camX, final double camY, final double camZ, final boolean lodOcclusion) {
        RenderSystem.assertOnRenderThread();
        final boolean blended = materials != null && materials.getBlended();
        final boolean depthWrite = blended && GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        pass.setupRenderState();
        // After the pass's own setup, which binds the world lightmap to slot 2, and before the samplers below
        // read the slots: a portrait drawn full-bright swaps in its own.
        if (this.vs$portraitLightmap >= 0) RenderSystem.setShaderTexture(2, this.vs$portraitLightmap);
        boolean profilerPushed = false;
        ShaderInstance shaderInstance = null;
        boolean shaderApplied = false;
        Uniform uniform = null;
        LodCompat.ShipShaderUniforms lodUniforms = null;
        boolean lodBound = false;
        int previousPlanes = -1;
        ShipMaterialUniforms uniforms = null;
        final int unit = ShipMaterialUniforms.TERRAIN_TEXTURE_UNIT;
        int previous = -1;
        try {
            this.minecraft.getProfiler().push("filterempty");
            profilerPushed = true;
            this.minecraft.getProfiler().popPush(() -> "render_" + renderType);
            final boolean bl = renderType != RenderType.translucent();
            final ListIterator objectListIterator = chunksToRender.listIterator(bl ? 0 : chunksToRender.size());

            shaderInstance = materials == null && piece == null ? null : VSRenderTypes.Companion.getShipMaterialShader();
            if (shaderInstance == null && (VSGameConfig.CLIENT.getBetterVanillaShipShading() || lodOcclusion)) {
                final ShaderInstance shipShader = VSRenderTypes.Companion.shipShaderFor(renderType);
                if (shipShader != null) shaderInstance = shipShader;
            }
            if (shaderInstance == null) shaderInstance = RenderSystem.getShader();

            for (int k = 0; k < 12; ++k) {
                final int l = RenderSystem.getShaderTexture(k);
                shaderInstance.setSampler("Sampler" + k, l);
            }

            if (shaderInstance.MODEL_VIEW_MATRIX != null) {
                shaderInstance.MODEL_VIEW_MATRIX.set(poseStack.last().pose());
            }
            if (shaderInstance.PROJECTION_MATRIX != null) {
                shaderInstance.PROJECTION_MATRIX.set(matrix4f);
            }
            if (shaderInstance.INVERSE_VIEW_ROTATION_MATRIX != null) {
                shaderInstance.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
            }
            if (shaderInstance.COLOR_MODULATOR != null) {
                shaderInstance.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
            }

            vs$updateShipFog();

            if (shaderInstance.FOG_START != null) {
                shaderInstance.FOG_START.set(this.vs$shipFog[0]);
            }
            if (shaderInstance.FOG_END != null) {
                shaderInstance.FOG_END.set(this.vs$shipFog[1]);
            }
            if (shaderInstance.FOG_COLOR != null) {
                shaderInstance.FOG_COLOR.set(RenderSystem.getShaderFogColor());
            }
            if (shaderInstance.FOG_SHAPE != null) {
                shaderInstance.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
            }
            if (shaderInstance.TEXTURE_MATRIX != null) {
                shaderInstance.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
            }
            if (shaderInstance.GAME_TIME != null) {
                shaderInstance.GAME_TIME.set(RenderSystem.getShaderGameTime());
            }

            RenderSystem.setupShaderLights(shaderInstance);
            shaderInstance.apply();
            shaderApplied = true;
            uniform = shaderInstance.CHUNK_OFFSET;

            final int disableShadeLoc = this.vs$disableShadeUniforms.computeIfAbsent(
                shaderInstance, s -> GL20.glGetUniformLocation(s.getId(), "vs_DisableShipShade"));
            if (disableShadeLoc >= 0) {
                GL20.glUniform1i(disableShadeLoc, VSGameConfig.CLIENT.getBetterVanillaShipShading() ? 0 : 1);
            }
            lodUniforms = this.vs$lodShaderUniforms.computeIfAbsent(
                shaderInstance, s -> LodCompat.ShipShaderUniforms.lookup(s.getId()));
            if (lodOcclusion) {
                lodBound = true;
                LodCompat.bindShipShader(lodUniforms);
            } else {
                LodCompat.disableShipShader(lodUniforms);
            }

            final boolean pieceShader = shaderInstance == VSRenderTypes.Companion.getShipMaterialShader();
            previousPlanes = pieceShader ? NativeShipPieces.bind(shaderInstance.getId(), piece, camX, camY, camZ) : -1;
            if (pieceShader) {
                GL20.glUniform1i(GL20.glGetUniformLocation(shaderInstance.getId(), "vs_PieceCutout"),
                    piece == null ? 0 : renderType == RenderType.cutout() ? 1 : renderType == RenderType.cutoutMipped() ? 2 : 0);
            }
            uniforms = pieceShader ? ShipMaterialUniforms.forShader(shaderInstance) : null;
            previous = uniforms == null ? -1 : uniforms.bindTable(materials == null ? null : materials.getTable(), unit);
            if (uniforms != null) {
                uniforms.select(materials);
                uniforms.setDeferredLayer(renderType);
            }
            if (blended) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
            }
            while (bl ? objectListIterator.hasNext() : objectListIterator.hasPrevious()) {
                final RenderChunkInfo renderChunkInfo2 = bl ? (RenderChunkInfo) objectListIterator.next() : (RenderChunkInfo) objectListIterator.previous();
                final ChunkRenderDispatcher.RenderChunk renderChunk = ((RenderChunkInfoAccessor) renderChunkInfo2).getChunk();
                if (!renderChunk.getCompiledChunk().isEmpty(renderType)) {
                    final VertexBuffer vertexBuffer = renderChunk.getBuffer(renderType);
                    final BlockPos blockPos = renderChunk.getOrigin();
                    if (uniform != null) {
                        uniform.set((float) ((double) blockPos.getX() - d), (float) ((double) blockPos.getY() - e), (float) ((double) blockPos.getZ() - f));
                        uniform.upload();
                    }

                    if (uniforms != null) uniforms.origin(blockPos.getX() - (ship.getChunkClaim().getXStart() << 4),
                        blockPos.getY(), blockPos.getZ() - (ship.getChunkClaim().getZStart() << 4));
                    vertexBuffer.bind();
                    vertexBuffer.draw();
                }
            }
        } finally {
            NativeShipPieces.restore(previousPlanes);
            ShipMaterialUniforms.restoreTable(previous, unit);
            if (blended) RenderSystem.depthMask(depthWrite);
            if (uniform != null) uniform.set(new Vector3f());
            if (lodBound) {
                LodCompat.disableShipShader(lodUniforms);
                LodCompat.unbindShipShader();
            }
            if (shaderApplied) shaderInstance.clear();
            VertexBuffer.unbind();
            if (profilerPushed) this.minecraft.getProfiler().pop();
            pass.clearRenderState();
        }
    }

    @Unique
    private boolean vs$hasAllActiveChunksLoaded(final ClientShip ship) {
        if (level == null) {
            return false;
        }
        final boolean[] anyActive = {false};
        final boolean[] allLoaded = {true};
        ship.getActiveChunksSet().forEach((x, z) -> {
            anyActive[0] = true;
            if (level.getChunkSource().getChunkNow(x, z) == null) {
                allLoaded[0] = false;
            }
        });
        return anyActive[0] && allLoaded[0];
    }

    @Override
    public boolean vs$hasCompiledShipGeometry(final ClientShip ship) {
        if (level == null || viewArea == null) {
            return false;
        }
        final ObjectList<RenderChunkInfo> chunks = shipRenderChunks.get(ship);
        if (chunks != null && !chunks.isEmpty()) {
            boolean anyRenderable = false;
            boolean allCompiled = true;
            for (int i = 0; i < chunks.size(); i++) {
                final ChunkRenderDispatcher.RenderChunk renderChunk =
                    ((RenderChunkInfoAccessor) chunks.get(i)).getChunk();
                final ChunkRenderDispatcher.CompiledChunk compiled = renderChunk.getCompiledChunk();
                if (compiled == ChunkRenderDispatcher.CompiledChunk.UNCOMPILED) {
                    allCompiled = false;
                } else if (!compiled.hasNoRenderableLayers()) {
                    anyRenderable = true;
                }
            }
            if (anyRenderable && (allCompiled || !vs$hasAllActiveChunksLoaded(ship))) {
                vs$syncRenderableChunkCachesIfCompiledChanged();
                return true;
            }
            return false;
        }
        if (!vs$hasAllActiveChunksLoaded(ship)) {
            return false;
        }
        final ShipSectionCache cache = vs$getShipSectionCache(ship);
        if (cache.sections.isEmpty()) {
            return false;
        }
        final IVSViewAreaMethods shipViewArea = (IVSViewAreaMethods) viewArea;
        boolean anyRenderable = false;
        for (int i = 0; i < cache.sections.size(); i++) {
            final ShipSectionCandidate candidate = cache.sections.get(i);
            final ChunkRenderDispatcher.RenderChunk renderChunk =
                shipViewArea.vs$getShipRenderChunk(candidate.x, candidate.y, candidate.z);
            if (renderChunk == null) {
                return false;
            }
            final ChunkRenderDispatcher.CompiledChunk compiled = renderChunk.getCompiledChunk();
            if (compiled == ChunkRenderDispatcher.CompiledChunk.UNCOMPILED) {
                return false;
            }
            if (!compiled.hasNoRenderableLayers()) {
                anyRenderable = true;
            }
        }
        return anyRenderable;
    }

    @Override
    public boolean vs$hasDeferredVanillaShips() {
        return this.vs$hasDeferredVanillaShips && this.vs$deferredPoseCaptured && !this.vs$deferredVanillaShipsDrawn;
    }

    @Override
    public void vs$drawDeferredVanillaShipLayer(final RenderType renderType, final Matrix4f projectionMatrix) {
        if (!vs$hasDeferredVanillaShips()) {
            return;
        }
        vs$drawVanillaShipLayer((LevelRenderer) (Object) this, renderType, this.vs$deferredPoseStack,
            this.vs$deferredCamX, this.vs$deferredCamY, this.vs$deferredCamZ, projectionMatrix, true);
    }

    @Override
    public void vs$finishDeferredVanillaShips() {
        this.vs$deferredVanillaShipsDrawn = true;
    }

    @Override
    public void vs$renderNestedShipView(final Runnable draw) {
        final VisibleChunkData outer = vs$captureShipVisibleChunks();
        final var outerChunks = renderChunksInFrustum;
        final boolean started = vs$emittedShipsStartRenderingThisFrame;
        final int tail = vs$lastShipFrustumTailCount;
        final Frustum outerFrustum = vs$lastFrustum;
        final Matrix4f outerDeferredPose = new Matrix4f(this.vs$deferredPoseStack.last().pose());
        final Matrix3f outerDeferredNormal = new Matrix3f(this.vs$deferredPoseStack.last().normal());
        final double outerDeferredCamX = this.vs$deferredCamX;
        final double outerDeferredCamY = this.vs$deferredCamY;
        final double outerDeferredCamZ = this.vs$deferredCamZ;
        final boolean outerDeferredPoseCaptured = this.vs$deferredPoseCaptured;
        final boolean outerHasDeferredVanillaShips = this.vs$hasDeferredVanillaShips;
        final boolean outerDeferredVanillaShipsDrawn = this.vs$deferredVanillaShipsDrawn;
        final boolean outerDeferredLodDepthAvailable = this.vs$deferredLodDepthAvailable;
        final double outerDeferredLodNearClipSq = this.vs$deferredLodNearClipSq;
        final double outerDeferredOverpaintSq = this.vs$deferredOverpaintSq;
        final float outerShipFog0 = this.vs$shipFog[0];
        final float outerShipFog1 = this.vs$shipFog[1];
        final boolean outerShipFogFrameReady = this.vs$shipFogFrameReady;
        final float outerShipFogInputStart = this.vs$shipFogInputStart;
        final float outerShipFogInputEnd = this.vs$shipFogInputEnd;
        renderChunksInFrustum = new ObjectArrayList<>(outerChunks);
        vs$resetLodFrameState();
        vs$setNeedsFrustumUpdate();
        try {
            draw.run();
        } finally {
            renderChunksInFrustum = outerChunks;
            vs$reloadShipVisibleChunks(outer);
            vs$lastShipFrustumTailCount = tail;
            vs$lastFrustum = outerFrustum;
            vs$emittedShipsStartRenderingThisFrame = started;
            this.vs$deferredPoseStack.last().pose().set(outerDeferredPose);
            this.vs$deferredPoseStack.last().normal().set(outerDeferredNormal);
            this.vs$deferredCamX = outerDeferredCamX;
            this.vs$deferredCamY = outerDeferredCamY;
            this.vs$deferredCamZ = outerDeferredCamZ;
            this.vs$deferredPoseCaptured = outerDeferredPoseCaptured;
            this.vs$hasDeferredVanillaShips = outerHasDeferredVanillaShips;
            this.vs$deferredVanillaShipsDrawn = outerDeferredVanillaShipsDrawn;
            this.vs$deferredLodDepthAvailable = outerDeferredLodDepthAvailable;
            this.vs$deferredLodNearClipSq = outerDeferredLodNearClipSq;
            this.vs$deferredOverpaintSq = outerDeferredOverpaintSq;
            this.vs$shipFog[0] = outerShipFog0;
            this.vs$shipFog[1] = outerShipFog1;
            this.vs$shipFogFrameReady = outerShipFogFrameReady;
            this.vs$shipFogInputStart = outerShipFogInputStart;
            this.vs$shipFogInputEnd = outerShipFogInputEnd;
            vs$setNeedsFrustumUpdate();
        }
    }

    @Override
    public VisibleChunkData vs$captureShipVisibleChunks() {
        WeakHashMap<ClientShip, ObjectList<RenderChunkInfo>> temp = new WeakHashMap<>();
        shipRenderChunks.forEach((ship, chunks) -> {
            ObjectArrayList<RenderChunkInfo> subTemp = new ObjectArrayList<>();
            chunks.forEach(subTemp::add);
            temp.put(ship, subTemp);
        });
        return new VisibleChunkData(temp, vs$visibileShipChunks);
    }

    @Override
    public void vs$reloadShipVisibleChunks(VisibleChunkData data) {
        this.vs$visibileShipChunks = data.visibleShipChunks();
        shipRenderChunks.forEach((ship, chunks) -> chunks.clear());
        shipRenderChunks.clear();
        this.shipRenderChunks.putAll(data.shipRenderChunks());
        this.vs$shipSectionCaches.clear();
        this.vs$renderableLayerCachesDirty = true;
        this.vs$lastCompiledChunkSignature = Long.MIN_VALUE;
        this.vs$lastCompiledChunkCount = -1;
    }

}
