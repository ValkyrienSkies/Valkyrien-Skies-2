package org.valkyrienskies.mod.common.render.batched;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.primitives.AABBdc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.VSClientGameUtils;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.config.ConfigType;
import org.valkyrienskies.mod.common.config.ShipRendererKt;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;
import org.valkyrienskies.mod.common.distant.DistantShipSnapshots;
import org.valkyrienskies.mod.common.networking.DistantShipTransforms;
import org.valkyrienskies.mod.common.networking.PacketDistantShip;
import org.valkyrienskies.mod.common.networking.PacketDistantShipSections;
import org.valkyrienskies.mod.common.networking.PacketDistantShipTransforms;
import org.valkyrienskies.mod.common.networking.PacketRemoveDistantShips;
import org.valkyrienskies.mod.common.networking.PacketShipRenderDistance;
import org.valkyrienskies.mod.common.networking.VsMessages;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;
import org.valkyrienskies.mod.compat.lod.LodCompat;
import org.valkyrienskies.mod.compat.lod.LodOcclusionTest;
import org.valkyrienskies.mod.mixinducks.client.render.LevelRendererVanillaDuck;

/**
 * Client side of distant ships: render-only copies of ships beyond the ship load distance, out to the player's view
 * distance (vanilla render distance or LOD distance, whichever is larger).
 *
 * <p>A copy is not drawn while its loaded ship draws. The server sends copies of loaded ships near the edge of the
 * load distance ahead of time, so when such a ship unloads its copy takes over in the same frame.
 *
 * <p>Everything here runs on the client thread. Packet handlers must hand their packets over to it.
 */
public final class DistantShips {

    private static final Logger LOGGER = LogManager.getLogger("Valkyrien Skies Distant Ships");

    private static final long REMOVE_GRACE_NANOS = 5_000_000_000L;
    private static final long OTHER_RENDERER_DELAY_NANOS = 1_000_000_000L;
    static final int MAX_SECTIONS_PER_FRAME = 16;
    static final long MAX_BUILD_NANOS_PER_FRAME = 2_000_000L;
    static final int OFFSCREEN_MAX_SECTIONS_PER_FRAME = 4;
    static final long OFFSCREEN_BUILD_NANOS_PER_FRAME = 1_000_000L;
    private static final long NANOS_PER_TICK = 50_000_000L;

    private static final class LevelState {
        final Long2ObjectOpenHashMap<DistantShipRenderObject> ships = new Long2ObjectOpenHashMap<>();
        final Long2LongOpenHashMap loadedSince = new Long2LongOpenHashMap();
        final Long2LongOpenHashMap latestShipSeq = new Long2LongOpenHashMap();
        long packetSeq = 0L;
        boolean closed = false;

        void freeMeshes() {
            for (final DistantShipRenderObject ship : ships.values()) {
                ship.freeMesh();
            }
        }

        void close() {
            closed = true;
            for (final DistantShipRenderObject ship : ships.values()) {
                ship.close();
            }
            ships.clear();
            loadedSince.clear();
            latestShipSeq.clear();
        }
    }

    private static final class BuildCandidate {
        DistantShipRenderObject ship;
        boolean visible;
        boolean missingMesh;
        boolean inProgress;
        double distanceSq;
    }

    private static final Comparator<BuildCandidate> CANDIDATE_ORDER = (a, b) -> {
        int cmp = Boolean.compare(b.visible, a.visible);
        if (cmp != 0) return cmp;
        cmp = Boolean.compare(b.missingMesh, a.missingMesh);
        if (cmp != 0) return cmp;
        cmp = Boolean.compare(b.inProgress, a.inProgress);
        if (cmp != 0) return cmp;
        cmp = Double.compare(a.distanceSq, b.distanceSq);
        if (cmp != 0) return cmp;
        return Long.compare(a.ship.id, b.ship.id);
    };

    private static final IdentityHashMap<ClientLevel, LevelState> LEVELS = new IdentityHashMap<>();
    private static final DistantShipBlockView VIEW = new DistantShipBlockView();
    private static final ArrayList<BuildCandidate> BUILD_CANDIDATES = new ArrayList<>();
    private static final ArrayList<BuildCandidate> CANDIDATE_POOL = new ArrayList<>();
    static Executor decodeExecutor = Util.backgroundExecutor();
    static Executor clientExecutor = null;

    private static long frame = 1;
    private static int lastBudgetFrameToken = Integer.MIN_VALUE;
    private static int frameSectionsRemaining;
    private static long frameNanosRemaining;
    private static int frameOffscreenSectionsRemaining;
    private static long frameOffscreenNanosRemaining;
    private static boolean frameBuiltAnySection;

    private static int sentDistance = -1;
    private static boolean sentEnabled;
    private static String sentDimension;
    private static ClientLevel sentLevel;
    private static volatile boolean viewDistanceDirty = true;

    static {
        VSGameEvents.INSTANCE.getConfigUpdated().on(entries -> {
            for (final VSGameEvents.ConfigUpdateEntry entry : entries) {
                if (entry.getConfigType() == ConfigType.CLIENT
                    && (entry.getName().equals("shipRenderDistance") || entry.getName().equals("renderDistantShips"))) {
                    markViewDistanceDirty();
                    return;
                }
            }
        });
    }

    private DistantShips() {
    }

    // region Packets

    public static void onShip(final PacketDistantShip packet) {
        final ClientLevel current = Minecraft.getInstance().level;
        if (current == null) {
            return;
        }
        onShip(current, current.registryAccess().registryOrThrow(Registries.BIOME), packet);
    }

    static void onShip(final ClientLevel current, final Registry<Biome> biomes, final PacketDistantShip packet) {
        if (current == null || !packet.getDimension().equals(VSGameUtilsKt.getDimensionId(current))) {
            return;
        }
        if (!VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips()) {
            return;
        }
        final double[] transform = packet.getTransform();
        if (transform.length < DistantShipTransforms.SIZE) {
            return;
        }
        final LevelState state = stateFor(current, true);
        final long shipId = packet.getShipId();
        final long seq = ++state.packetSeq;
        state.latestShipSeq.put(shipId, seq);

        DistantShipRenderObject ship = state.ships.get(shipId);
        if (ship == null) {
            ship = new DistantShipRenderObject(shipId, packet.getDimension());
            state.ships.put(shipId, ship);
            ship.setTransform(transform, 0);
            ship.setShipAABB(packet.getShipAABB());
            ship.updatePose(0);
        } else {
            ship.blendTo(transform, 0, packet.getTransformIntervalTicks() * NANOS_PER_TICK);
        }
        ship.removeRequestedNanos = -1;
        ship.decodingRevision = packet.getRevision();
        ship.queuedSections.clear();

        final DistantShipRenderObject targetShip = ship;
        final Executor mainThread = clientExecutor != null
            ? clientExecutor
            : task -> Minecraft.getInstance().execute(task);
        CompletableFuture.supplyAsync(() -> {
            final DistantShipSnapshots.Decoded decoded = new DistantShipSnapshots.Decoded(
                new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>());
            try {
                if (!DistantShipSnapshots.decode(packet.getSnapshot(), biomes, decoded)) {
                    return null;
                }
                return decoded;
            } catch (final RuntimeException e) {
                LOGGER.warn("Could not read distant ship {}", shipId, e);
                return null;
            }
        }, decodeExecutor).whenComplete((decoded, error) -> mainThread.execute(() -> {
            if (state.closed || LEVELS.get(current) != state
                || state.latestShipSeq.get(shipId) != seq || state.ships.get(shipId) != targetShip) {
                return;
            }
            if (error != null) {
                LOGGER.warn("Could not decode distant ship {}", shipId, error);
            }
            targetShip.decodingRevision = -1;
            if (decoded == null || error != null) {
                targetShip.queuedSections.clear();
                if (!targetShip.hasSnapshot()) {
                    state.ships.remove(shipId, targetShip);
                    targetShip.close();
                }
                return;
            }
            targetShip.setSnapshot(packet.getRevision(), packet.getShipAABB(), decoded);
            targetShip.updatePose(0);
            for (final PacketDistantShipSections queued : targetShip.queuedSections) {
                applySections(targetShip, biomes, queued);
            }
            targetShip.queuedSections.clear();
        }));
    }

    public static void onSections(final PacketDistantShipSections packet) {
        final ClientLevel current = Minecraft.getInstance().level;
        if (current == null) {
            return;
        }
        onSections(current, current.registryAccess().registryOrThrow(Registries.BIOME), packet);
    }

    static void onSections(final ClientLevel current, final Registry<Biome> biomes,
        final PacketDistantShipSections packet) {
        if (!packet.getDimension().equals(VSGameUtilsKt.getDimensionId(current))) {
            return;
        }
        final LevelState state = stateFor(current, false);
        final DistantShipRenderObject ship = state == null ? null : state.ships.get(packet.getShipId());
        if (ship == null) {
            return;
        }
        if (ship.decodingRevision >= 0) {
            ship.queuedSections.add(packet);
            return;
        }
        applySections(ship, biomes, packet);
    }

    private static void applySections(final DistantShipRenderObject ship, final Registry<Biome> biomes,
        final PacketDistantShipSections packet) {
        if (!ship.hasSnapshot() || ship.revision() != packet.getBaseRevision()) {
            LOGGER.debug("Ignoring sections of distant ship {} for revision {}, it has {}",
                ship.id, packet.getBaseRevision(), ship.revision());
            return;
        }
        final DistantShipSnapshots.Decoded decoded = new DistantShipSnapshots.Decoded(
            new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>(), new Long2ObjectOpenHashMap<>());
        try {
            if (!DistantShipSnapshots.decode(packet.getSections(), biomes, decoded)) {
                return;
            }
        } catch (final RuntimeException e) {
            LOGGER.warn("Could not read the changed sections of distant ship {}", ship.id, e);
            return;
        }
        ship.applySections(packet.getRevision(), packet.getShipAABB(), decoded, packet.getRemovedSections());
    }

    static void putForTest(final ClientLevel level, final DistantShipRenderObject ship) {
        stateFor(level, true).ships.put(ship.id, ship);
    }

    public static void onTransforms(final PacketDistantShipTransforms packet) {
        final ClientLevel current = Minecraft.getInstance().level;
        final LevelState state = current == null ? null : LEVELS.get(current);
        if (state == null || state.ships.isEmpty()
            || !packet.getDimension().equals(VSGameUtilsKt.getDimensionId(current))) {
            return;
        }
        final long[] ids = packet.getShipIds();
        final double[] transforms = packet.getTransforms();
        final long blendNanos = packet.getIntervalTicks() * NANOS_PER_TICK;
        for (int i = 0; i < ids.length; i++) {
            final int offset = i * DistantShipTransforms.SIZE;
            if (offset + DistantShipTransforms.SIZE > transforms.length) {
                break;
            }
            final DistantShipRenderObject ship = state.ships.get(ids[i]);
            if (ship != null) {
                ship.blendTo(transforms, offset, blendNanos);
            }
        }
    }

    public static void onRemove(final PacketRemoveDistantShips packet) {
        final long now = System.nanoTime();
        for (final LevelState state : LEVELS.values()) {
            for (final long id : packet.getShipIds()) {
                state.latestShipSeq.put(id, ++state.packetSeq);
                final DistantShipRenderObject ship = state.ships.get(id);
                if (ship != null) {
                    ship.decodingRevision = -1;
                    ship.queuedSections.clear();
                    if (!ship.hasSnapshot()) {
                        state.ships.remove(id, ship);
                        ship.close();
                    } else if (ship.removeRequestedNanos < 0) {
                        ship.removeRequestedNanos = now;
                    }
                }
            }
        }
    }

    // endregion

    /** Report the view distance to the server again on the next client tick. Safe to call from any thread. */
    public static void markViewDistanceDirty() {
        viewDistanceDirty = true;
    }

    public static void tick(final Minecraft minecraft) {
        final ClientLevel current = minecraft.level;
        if (current == null || minecraft.getConnection() == null) {
            return;
        }
        final boolean levelChanged = current != sentLevel;
        if (!levelChanged && !viewDistanceDirty) {
            return;
        }
        viewDistanceDirty = false;
        if (!VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips() && !LEVELS.isEmpty()) {
            clear();
        }
        if (levelChanged && sentLevel != null) {
            releaseLevel(sentLevel);
        }
        final String dimension = VSGameUtilsKt.getDimensionId(current);
        final int distance = viewDistanceBlocks(minecraft);
        final boolean enabled = VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips();
        if (!levelChanged && distance == sentDistance && enabled == sentEnabled && dimension.equals(sentDimension)) {
            return;
        }
        sentDistance = distance;
        sentEnabled = enabled;
        sentLevel = current;
        sentDimension = dimension;
        VsMessages.INSTANCE.getSHIP_RENDER_DISTANCE()
            .sendToServer(new PacketShipRenderDistance(distance, enabled, dimension));
    }

    public static int viewDistanceBlocks(final Minecraft minecraft) {
        final var config = VSGameConfig.CLIENT.getDistantShips();
        if (config.getShipRenderDistance() > 0) {
            return config.getShipRenderDistance() * 16;
        }
        return Math.max(minecraft.options.getEffectiveRenderDistance() * 16, LodCompat.renderDistanceBlocks());
    }

    /** Squared distance from the camera to the furthest corner of any distant ship, for the projection's far plane. */
    public static double farthestCornerDistanceSq(final Vec3 camera) {
        final ClientLevel current = ShipRenderViews.getRenderLevel();
        final LevelState state = current == null ? null : LEVELS.get(current);
        if (state == null || state.ships.isEmpty()) {
            return 0.0;
        }
        final double maxDist = ShipRenderViews.shipRenderDistanceOverrideBlocks();
        final double maxDistSq = Double.isFinite(maxDist) ? maxDist * maxDist : Double.POSITIVE_INFINITY;
        double farthest = 0.0;
        for (final DistantShipRenderObject ship : state.ships.values()) {
            if (!ship.hasSnapshot()) {
                continue;
            }
            final AABBdc aabb = ship.renderWorldAABB();
            if (Double.isFinite(maxDistSq)
                && VSClientGameUtils.distanceToAabbSq(aabb, camera.x, camera.y, camera.z) > maxDistSq) {
                continue;
            }
            farthest = Math.max(farthest, VSClientGameUtils.farthestCornerDistanceSq(
                aabb, camera.x, camera.y, camera.z));
        }
        return farthest;
    }

    /**
     * Add the distant ships to draw this frame to {@code out}, building at most one mesh.
     *
     * @param loaded the batched renderer's loaded ships, by ship id
     */
    static void collect(final ClientLevel current, final Long2ObjectMap<ShipRenderObject> loaded,
        final List<BatchedShipDrawable> out) {
        if (!VSGameConfig.CLIENT.getDistantShips().getRenderDistantShips()) {
            if (!LEVELS.isEmpty()) {
                clear();
            }
            return;
        }
        final LevelState state = stateFor(current, false);
        if (state == null || state.ships.isEmpty()) {
            return;
        }
        frame++;
        final long now = System.nanoTime();
        final var loadedShips = VSGameUtilsKt.getShipObjectWorld(current).getLoadedShips();

        final var iterator = state.ships.long2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            final DistantShipRenderObject ship = iterator.next().getValue();
            final long id = ship.id;
            final ClientShip loadedShip = loadedShips.getById(id);
            final boolean loadedDraws = loadedShipDraws(id, loadedShip, loaded.get(id), state.loadedSince, now);
            ship.suppressed = loadedDraws;

            if (ship.removeRequestedNanos >= 0
                && (loadedDraws || loadedShip == null || now - ship.removeRequestedNanos > REMOVE_GRACE_NANOS)) {
                ship.close();
                iterator.remove();
                continue;
            }
            if (loadedDraws) {
                continue;
            }
            ship.updatePose(frame);
            if (ship.getMesh() != null || ship.needsMesh()) {
                out.add(ship);
            }
        }
        if (!state.loadedSince.isEmpty()) {
            final var loadedIterator = state.loadedSince.keySet().iterator();
            while (loadedIterator.hasNext()) {
                if (loadedShips.getById(loadedIterator.nextLong()) == null) {
                    loadedIterator.remove();
                }
            }
        }
    }

    static void buildPendingMeshes(final ClientLevel current, final BlockRenderDispatcher dispatcher,
        final ShipSectionCompiler compiler, final AnimatedSpriteIndex spriteIndex,
        final Frustum frustum, final LodOcclusionTest lodOcclusion,
        final double camX, final double camY, final double camZ, final int frameToken) {
        final LevelState state = stateFor(current, false);
        if (state == null || state.ships.isEmpty()) {
            return;
        }
        boolean anyPending = false;
        for (final DistantShipRenderObject ship : state.ships.values()) {
            if (!ship.suppressed && ship.needsMesh()) {
                anyPending = true;
                break;
            }
        }
        if (!anyPending) {
            return;
        }
        final Predicate<AABBdc> visibleTest = aabb ->
            (frustum == null || frustum.isVisible(VectorConversionsMCKt.toMinecraft(aabb)))
                && (lodOcclusion == null || !lodOcclusion.isHidden(aabb));
        buildPendingMeshes(current, visibleTest, System::nanoTime,
            DistantShipRenderObject.compilerFor(dispatcher, compiler, VIEW, spriteIndex),
            camX, camY, camZ, frameToken);
    }

    static void buildPendingMeshes(final ClientLevel current, final Predicate<AABBdc> visibleTest,
        final LongSupplier nanoClock, final DistantShipRenderObject.SectionStepCompiler stepCompiler,
        final double camX, final double camY, final double camZ, final int frameToken) {
        if (frameToken != lastBudgetFrameToken) {
            lastBudgetFrameToken = frameToken;
            frameSectionsRemaining = MAX_SECTIONS_PER_FRAME;
            frameNanosRemaining = MAX_BUILD_NANOS_PER_FRAME;
            frameOffscreenSectionsRemaining = OFFSCREEN_MAX_SECTIONS_PER_FRAME;
            frameOffscreenNanosRemaining = OFFSCREEN_BUILD_NANOS_PER_FRAME;
            frameBuiltAnySection = false;
        }
        if (frameSectionsRemaining <= 0) {
            return;
        }
        final LevelState state = stateFor(current, false);
        if (state == null || state.ships.isEmpty()) {
            return;
        }
        final double maxDist = ShipRenderViews.shipRenderDistanceOverrideBlocks();
        final double maxDistSq = Double.isFinite(maxDist) ? maxDist * maxDist : Double.POSITIVE_INFINITY;

        try {
            for (final DistantShipRenderObject ship : state.ships.values()) {
                if (ship.suppressed || !ship.needsMesh()) {
                    continue;
                }
                final AABBdc worldAABB = ship.renderWorldAABB();
                final double distSq = VSClientGameUtils.distanceToAabbSq(worldAABB, camX, camY, camZ);
                if (Double.isFinite(maxDistSq) && distSq > maxDistSq) {
                    continue;
                }
                final BuildCandidate candidate = CANDIDATE_POOL.isEmpty()
                    ? new BuildCandidate()
                    : CANDIDATE_POOL.remove(CANDIDATE_POOL.size() - 1);
                candidate.ship = ship;
                candidate.visible = visibleTest.test(worldAABB);
                candidate.missingMesh = ship.getMesh() == null;
                candidate.inProgress = ship.isBuildInProgress();
                candidate.distanceSq = distSq;
                BUILD_CANDIDATES.add(candidate);
            }
            if (BUILD_CANDIDATES.isEmpty()) {
                return;
            }
            BUILD_CANDIDATES.sort(CANDIDATE_ORDER);

            for (int i = 0; i < BUILD_CANDIDATES.size(); i++) {
                final BuildCandidate candidate = BUILD_CANDIDATES.get(i);
                final int maxSections = candidate.visible
                    ? frameSectionsRemaining
                    : Math.min(frameSectionsRemaining, frameOffscreenSectionsRemaining);
                if (maxSections <= 0) {
                    break;
                }
                final long budgetNanos = candidate.visible
                    ? frameNanosRemaining
                    : Math.min(frameNanosRemaining, frameOffscreenNanosRemaining);
                final long passStart = nanoClock.getAsLong();
                final long deadline = passStart + budgetNanos;
                final boolean allowFirstOverBudget = !frameBuiltAnySection;
                if (!allowFirstOverBudget && passStart >= deadline) {
                    break;
                }
                final int built = candidate.ship.buildMeshStep(
                    current, maxSections, deadline, allowFirstOverBudget, stepCompiler);
                final long elapsed = Math.max(0L, nanoClock.getAsLong() - passStart);
                frameNanosRemaining -= elapsed;
                frameSectionsRemaining -= built;
                if (!candidate.visible) {
                    frameOffscreenNanosRemaining -= elapsed;
                    frameOffscreenSectionsRemaining -= built;
                }
                if (built > 0) {
                    frameBuiltAnySection = true;
                }
            }
        } finally {
            for (int i = 0; i < BUILD_CANDIDATES.size(); i++) {
                final BuildCandidate candidate = BUILD_CANDIDATES.get(i);
                candidate.ship = null;
                CANDIDATE_POOL.add(candidate);
            }
            BUILD_CANDIDATES.clear();
        }
    }

    /** Whether the loaded counterpart of a distant ship is drawing, so the copy can step aside. */
    private static boolean loadedShipDraws(final long id, final ClientShip loadedShip,
        final ShipRenderObject batched, final Long2LongOpenHashMap loadedSince, final long now) {
        if (batched != null) {
            return !batched.isEmpty();
        }
        if (loadedShip == null || ShipRendererKt.getUsesBatchedRenderer(loadedShip)) {
            return false;
        }
        if (ShipRendererKt.getUsesTerrainChunkRenderer(loadedShip)
            && Minecraft.getInstance().levelRenderer instanceof final LevelRendererVanillaDuck vanilla) {
            return vanilla.vs$hasCompiledShipGeometry(loadedShip);
        }
        if (!loadedSince.containsKey(id)) {
            loadedSince.put(id, now);
        }
        return now - loadedSince.get(id) > OTHER_RENDERER_DELAY_NANOS;
    }

    private static LevelState stateFor(final ClientLevel target, final boolean create) {
        if (target == null) {
            return null;
        }
        LevelState state = LEVELS.get(target);
        if (state == null && create) {
            state = new LevelState();
            LEVELS.put(target, state);
        }
        return state;
    }

    static void releaseLevel(final ClientLevel target) {
        if (target == null) {
            return;
        }
        final LevelState removed = LEVELS.remove(target);
        if (removed != null) {
            removed.close();
        }
    }

    /** Free the GPU meshes, keeping the blocks so they can be built again. */
    static void freeMeshes() {
        for (final LevelState state : LEVELS.values()) {
            state.freeMeshes();
        }
    }

    /** Drop all distant ships. Call on the client thread. */
    public static void clear() {
        for (final LevelState state : LEVELS.values()) {
            state.close();
        }
        LEVELS.clear();
        lastBudgetFrameToken = Integer.MIN_VALUE;
    }

    /** Forget what was sent to the server, so the next tick reports the view distance again. */
    public static void onDisconnect() {
        clear();
        sentDistance = -1;
        sentDimension = null;
        sentLevel = null;
        viewDistanceDirty = true;
    }
}
