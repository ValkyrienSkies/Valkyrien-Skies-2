package org.valkyrienskies.mod.compat.sodium.shader;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import org.joml.Matrix3f;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.primitives.AABBdc;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import org.slf4j.LoggerFactory;

import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.render.ShipImage;

/**
 * GPU replacement for {@link VsWorldFromShipLightStorage}'s CPU stamp + BFS.
 *
 * <p>The CPU keeps only the work that is genuinely cheap: transforming each ship's cached voxel list
 * (see {@link VsShipVoxelCache}) into the per-frame emitter and occluder lists the fragment shaders
 * already read, allocating the sections the flood will touch, and handing the ship transforms over as
 * uniforms. Everything else — stamping voxels into the world grid, flooding light out of them, and
 * packing the result into the sampled section layout — happens in the five compute passes under
 * {@code assets/valkyrienskies/shaders/compute}.
 *
 * <p>The work splits into {@link #prepare} and {@link #dispatch} because the flood reads world
 * terrain opacity out of {@link VsShipLightStorage}, which is only finalised after the caller has run
 * its own light-section population. {@link #prepare} therefore publishes the volumes the flood needs
 * via {@link #floodRegions()} so that storage can be asked for them, and {@link #dispatch} runs once
 * everything it reads has been uploaded.
 */
public final class VsGpuLightFlood {
    /** Vanilla's maximum light level, and so the furthest a flood front can travel. */
    private static final int MAX_LIGHT_LEVEL = 15;
    /** Blocks of slack beyond the light's reach when sizing the tracked region; see its use below. */
    /**
     * Slack blocks beyond the light's reach when sizing the tracked region. Kept at zero: the region is
     * rounded out to whole sections anyway, and every extra block of slack costs section volume
     * cubically -- at 6 it more than doubled the section count for a 3x3x3 ship.
     */
    private static final int FLOOD_REGION_MARGIN = 0;
    /** Ceiling on live sections, bounding the working buffers at roughly 41 MB. */
    private static final int MAX_ACTIVE_SECTIONS = 512;

    /** Section bounds of this frame's ships and their light's reach, and of the frame the storage was last filled for. */
    private final IntArrayList bounds = new IntArrayList();
    private final IntArrayList lastBounds = new IntArrayList();
    private VsWorldFromShipLightStorage lastStorage;

    private static final int BIND_LIGHT_SRC = 0;
    private static final int BIND_LIGHT_DST = 1;
    private static final int BIND_OCCL = 2;
    private static final int BIND_SOLID = 3;
    private static final int BIND_LUT = 4;
    private static final int BIND_SECTIONS = 5;
    private static final int BIND_WORLD_LUT = 6;
    private static final int BIND_WORLD_SECTIONS = 7;
    private static final int BIND_SLOT_POS = 8;
    private static final int BIND_VOXELS = 9;
    private static final int BIND_COUNT = 10;
    private final int[] savedBuffer = new int[BIND_COUNT];
    private final long[] savedOffset = new long[BIND_COUNT];
    private final long[] savedSize = new long[BIND_COUNT];
    private int savedGeneric;

    private static final int CORE_VOXELS = 4096;      // 16^3
    /** Sections straight under ships that only list them, past the ones the flood covers; see VsShipShade.addColumns. */
    private final IntArrayList columns = new IntArrayList(), lastColumns = new IntArrayList();
    private long columnsAt = Long.MIN_VALUE / 2;
    private static final int MAX_LIST_SECTIONS = 1024;
    private boolean withoutFlood, lastAsked;
    /** What the sections that only list ships have in the buffer: their list by slot, and which slots those were last frame. */
    private final java.util.BitSet listing = new java.util.BitSet(), wasListing = new java.util.BitSet();
    private int[] listed = new int[0];
    private int listedInto = -1;
    /** The sections the flood was asked for, and how many sections there are with the columns' after the activeSections. */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet flooded = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private int sections;
    /** The ships' shadows and lamplight on their own grids, behind the sections in the same buffer. */
    private final VsShipShade shade = new VsShipShade();
    /** Ints per cell in the occlusion buffer: hull volume, sky mask, fill and ways in. VS_OCCL_STRIDE in the shaders. */
    private static final int OCCL_STRIDE = 6;
    private static final int CORE_SOLID_INTS = 128;   // 4096 bits
    private static final int SECTION_SIZE_INTS = VsWorldFromShipLightStorage.SECTION_SIZE_INTS;

    /** The most cuts a piece of a split ship can have; VS_MAX_CUTS in vs_light_cuts.glsl. One portal makes one. */
    private static final int MAX_CUTS = 16;
    private boolean warnedOfCuts;

    /** One ship's contribution to the stamp pass, or one piece's of a ship going through a portal. */
    private static final class ShipDispatch {
        final Matrix3f rotation = new Matrix3f();
        float posRelX;
        float posRelY;
        float posRelZ;
        // The same corner in absolute world coordinates, kept in double so the emitter and occluder
        // lists don't inherit the render-origin round trip's float error.
        double originX;
        double originY;
        double originZ;
        int firstVoxel;
        int voxelCount;
        long sourcePtr;
        // Exit cells: where this ship's light reaches open air. Uploaded into the tail of the same
        // buffer as the voxels, since they share the 8-byte packing.
        long exitSourcePtr;
        int firstExit;
        int exitCount;
        /** The cuts of a split ship's piece, relative to the render origin. */
        float[] cuts;
        int cutCount;
    }


    private VsComputeProgram clearProgram;
    private VsComputeProgram bakeProgram;
    private VsComputeProgram stampProgram;
    private VsComputeProgram seedProgram;
    private VsComputeProgram worldSeedProgram;
    private VsComputeProgram skyColumnProgram;
    private VsComputeProgram floodProgram;
    private VsComputeProgram packProgram;
    /** Whether this frame seeds and packs the world channel (VSGameConfig shipsBlockWorldLight). */
    private boolean worldChannel;
    private boolean programsFailed = false;

    private int lightABuffer = 0;
    private int lightBBuffer = 0;
    private int occlBuffer = 0;
    private int solidBuffer = 0;
    private int slotPosBuffer = 0;
    private int voxelBuffer = 0;

    private int lightABytes = 0;
    private int lightBBytes = 0;
    private int occlBytes = 0;
    private int solidBytes = 0;
    private int slotPosBytes = 0;
    private int voxelBytes = 0;

    private long stagingPtr = 0L;
    private long stagingBytes = 0L;
    private long uploadedVoxelSignature = Long.MIN_VALUE;
    private long voxelRevision = 0L;

    private final List<ShipDispatch> dispatches = new ArrayList<>();
    private final IntArrayList slotPositions = new IntArrayList();
    private final DoubleArrayList floodRegions = new DoubleArrayList();
    private final Vector3d scratchCorner = new Vector3d();
    private final Quaterniond scratchRotation = new Quaterniond();

    private int activeSections = 0;
    private int floodIterations = 0;
    // Per-frame state trace, enabled by -Dvs.floodtrace=true. Logs only on CHANGE, so a steady frame
    // costs nothing and any frame that alters the flood's inputs stands out next to a screenshot burst.
    private static final boolean TRACE = Boolean.getBoolean("vs.floodtrace");
    /**
     * Bench switch, -Dvs.floodbench=N. 1 skips every compute dispatch, 2 keeps the dispatches but runs
     * zero flood sweeps. Comparing the three against a normal run says whether frame time is going to
     * the GPU passes, to the flood loop specifically, or to the CPU work around them -- which guessing
     * from a frame-time delta alone cannot.
     */
    private static final int BENCH = Integer.getInteger("vs.floodbench", 0);
    private int traceSections = -1;
    private int traceVoxels = -1;
    private int traceIters = -1;
    private boolean traceValid;
    private long traceFrame;

    private int renderOriginX;
    private int renderOriginY;
    private int renderOriginZ;
    private boolean readyToDispatch = false;
    /**
     * Whether the packed grid can be trusted as the authority on where ship light reaches.
     *
     * <p>Deliberately STICKY across frames. The grid lives in GPU memory and survives between frames, so a
     * chunk drawn before this frame's dispatch simply samples last frame's grid, which is still real data.
     * Clearing this at the top of every prepare() instead made it a race: terrain batches drawn earlier in
     * the frame than the dispatch saw 0 and switched the occlusion gate off, which is a per-draw-batch
     * flicker that reads as a large permanent light leak — about a quarter of the screen in testing.
     * It is cleared only when the grid genuinely stops being maintained.
     */
    private boolean gridValid = false;

    /**
     * World-space AABBs the flood can reach, as {minX, minY, minZ, maxX, maxY, maxZ} runs. Published
     * so {@link VsShipLightStorage} can be asked for terrain opacity over the same volume before
     * {@link #dispatch} runs.
     */
    public DoubleArrayList floodRegions() {
        return floodRegions;
    }

    /** Whether the packed grid is authoritative this frame; drives {@code u_VsFloodGridValid}. */
    public boolean isGridValid() {
        return gridValid;
    }

    /** Whether there is only each ship's own light this frame; see VsDynamicLight.isWithoutFlood. */
    public boolean isWithoutFlood() {
        return withoutFlood;
    }

    /** True once the compute programs have failed to build, so callers can fall back permanently. */
    public boolean isBroken() {
        return programsFailed;
    }

    /**
     * CPU half of the frame: refresh the ship voxel caches, rebuild the occluder list (and the emitter
     * list when one is given),
     * allocate the sections the flood needs, and stage everything the compute passes will read.
     */
    public void prepare(final ClientLevel level, final Iterable<ClientShip> ships,
        final Predicate<AABBdc> filter, final VsShipVoxelCache voxelCache,
        final VsWorldFromShipLightStorage storage, final VsShipEmitterList emitters,
        final VsShipOccluderList occluders) {
        readyToDispatch = false;
        dispatches.clear();
        floodRegions.clear();
        worldChannel = VSGameConfig.CLIENT.getShipsBlockWorldLight();

        // The sections are only gone through again when a ship reaches into new ones or out of old ones.
        final boolean sameStorage = storage == lastStorage && storage.isGpuMode();
        lastStorage = storage;
        bounds.clear();
        storage.setGpuMode(true);
        voxelCache.beginFrame();
        shade.begin();
        if (emitters != null) emitters.beginFrame();
        occluders.beginFrame();

        final Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        renderOriginX = (int) Math.floor(camera.x);
        renderOriginY = (int) Math.floor(camera.y);
        renderOriginZ = (int) Math.floor(camera.z);

        int totalVoxels = 0;
        int totalExits = 0;
        long signature = 1469598103934665603L;
        int maxLight = 0;

        for (final ClientShip ship : ships) {
            VsShipVoxelCache.ShipVoxels voxels = null;
            // Every image of a ship reads the one copy of its voxels.
            int firstVoxel = 0, firstExit = 0, firstIndex = 0;
            for (final ShipImage image : ShipImage.of(level, ship)) {
                final AABBdc box = image.bounds();
                if (box == null || (filter != null && !filter.test(box))) {
                    continue;
                }
                if (voxels == null) {
                    voxels = voxelCache.get(level, ship);
                    if (voxels == null || voxels.count() == 0) {
                        break;
                    }
                    firstVoxel = totalVoxels;
                    firstExit = totalExits;
                    firstIndex = occluders.indexForShip(ship.getId(), ShipImage.count(level, ship));
                    totalVoxels += voxels.count();
                    totalExits += voxels.exitCount();
                    signature = (signature ^ ship.getId()) * 1099511628211L;
                    signature = (signature ^ voxels.count()) * 1099511628211L;
                    maxLight = Math.max(maxLight, voxels.maxExitLevel());
                }
                final Matrix4dc shipToWorld = image.shipToWorld();

                // shipToWorld is affine, so transforming the AABB-min voxel centre once here in double
                // precision and adding the rotated integer offset per voxel on the GPU is exact — and it
                // keeps the GPU's floats camera-relative, where they have plenty of precision.
                scratchCorner.set(voxels.minX() + 0.5, voxels.minY() + 0.5, voxels.minZ() + 0.5);
                shipToWorld.transformPosition(scratchCorner);

                final ShipDispatch dispatch = new ShipDispatch();
                fillRotation(shipToWorld, dispatch.rotation);
                dispatch.posRelX = (float) (scratchCorner.x - renderOriginX);
                dispatch.posRelY = (float) (scratchCorner.y - renderOriginY);
                dispatch.posRelZ = (float) (scratchCorner.z - renderOriginZ);
                dispatch.originX = scratchCorner.x;
                dispatch.originY = scratchCorner.y;
                dispatch.originZ = scratchCorner.z;
                dispatch.firstVoxel = firstVoxel;
                dispatch.voxelCount = voxels.count();
                dispatch.sourcePtr = voxels.pointer();
                dispatch.exitSourcePtr = voxels.exitPointer();
                dispatch.exitCount = voxels.exitCount();
                dispatch.firstExit = firstExit;
                fillCuts(image, dispatch);
                dispatches.add(dispatch);
                shade.add(ship.getId(), firstIndex + image.index(), image, voxels, (int) voxelCache.revision(), worldChannel);

                // Sections holding the ship's own voxels: solid bits, occluder strength, emitter seeds.
                VsShipLightStorage.addSections(bounds,
                    box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());

                appendListsAndFloodRegion(image, voxels, dispatch, emitters, occluders, firstIndex + image.index());
            }
        }

        // Exactly the light's own reach: the flood is the light now, not a mask that has to outrun a
        // second field, so there is nothing to overshoot and every extra sweep is wasted frame time.
        floodIterations = Math.max(0, Math.min(maxLight, MAX_LIGHT_LEVEL) - 1);
        // World light reaches as far as vanilla's does, which the sweeps have to cover whatever the ships carry.
        if (worldChannel) floodIterations = Math.max(floodIterations, MAX_LIGHT_LEVEL - 1);

        voxelRevision = voxelCache.revision();
        voxelCache.pruneUnused();
        // The sections that only list the ships that matter in them: the ground's under ships, settled once a second since it does
        // not move, and without a flood all that ships' light reaches.
        final boolean asked = VSGameConfig.CLIENT.getGpuDynamicLightFlood();
        final boolean moved = !sameStorage || !bounds.equals(lastBounds) || asked != lastAsked;
        if (moved || level.getGameTime() - columnsAt >= 20L) {
            columnsAt = level.getGameTime();
            columns.clear();
            shade.addColumns(level, columns);
        }
        final boolean sameSections = !moved && columns.equals(lastColumns);
        if (!sameSections) {
            lastAsked = asked;
            lastBounds.clear();
            lastBounds.addAll(bounds);
            lastColumns.clear();
            lastColumns.addAll(columns);
            storage.beginFrame();
            withoutFlood = !asked;
            for (int i = 0; i < bounds.size() && !withoutFlood; i += 6) {
                storage.ensureSections(bounds, i);
                withoutFlood = storage.requestedSections() > MAX_ACTIVE_SECTIONS;
            }
            flooded.clear();
            if (withoutFlood) {
                // More than the flood can take, or none wanted: every ship by itself.
                storage.beginFrame();
                shade.addReach(columns);
            } else {
                storage.addRequested(flooded);
            }
            final int most = storage.requestedSections() + MAX_LIST_SECTIONS;
            for (int i = 0; i < columns.size() && storage.requestedSections() < most; i += 6) {
                storage.ensureSections(columns, i);
            }
            storage.pruneUnused();
            listActiveSections(storage);
        } else if (storage.hasLingeringSections()) {
            // The ships are where they were, but sections they have left still count down to going.
            storage.pruneUnused();
            listActiveSections(storage);
        }
        if (withoutFlood) floodRegions.clear();

        storage.uploadForGpu(shade.layOut());
        if (sections == 0 || totalVoxels == 0) {
            // No light to have: the grid is empty, so it is not an authority on anything.
            gridValid = false;
            return;
        }
        // NOTE: zero exit cells is NOT this case. A sealed ship legitimately reaches open air nowhere,
        // and "no light escapes" is an answer, not a failure -- the passes still run and produce a
        // zeroed grid that correctly gates all of its light away. Treating it as an invalid grid
        // switched the gate off globally instead, so a sealed hull lit the ground at full strength
        // while an open one looked identical.

        if (TRACE) {
            traceFrame++;
            if (activeSections != traceSections || totalVoxels + totalExits != traceVoxels
                || floodIterations != traceIters || gridValid != traceValid) {
                LoggerFactory.getLogger("VS2-floodtrace").info(
                    "frame={} sections={} voxels={} exits={} iters={} gridValid={}",
                    traceFrame, activeSections, totalVoxels, totalExits, floodIterations, gridValid);
                traceSections = activeSections;
                traceVoxels = totalVoxels + totalExits;
                traceIters = floodIterations;
                traceValid = gridValid;
            }
        }
        // Exits live in the tail of the voxel buffer, so their offsets only become absolute once the
        // voxel region's final size is known.
        for (final ShipDispatch dispatch : dispatches) {
            dispatch.firstExit += totalVoxels;
        }
        if (activeSections > 0) uploadVoxels(totalVoxels, totalExits, signature);
        // The sections' ships go after the sections themselves, which stay from the last frame when they are the same.
        slotPositions.size(sections * 4);
        shade.findAlone(level);
        shade.listBySection(slotPositions, sections, storage.gpuTail(), !withoutFlood);
        uploadSlotPositions();
        if (activeSections > 0) ensureWorkingBuffers(storage.gpuSlots());
        readyToDispatch = true;
    }

    /**
     * Appends this ship's voxels to the per-frame emitter and occluder lists (which the fragment
     * shaders read for the continuous, sub-block-precise part of the lighting) and grows the flood
     * region to cover every emitter's reach.
     */
    private void appendListsAndFloodRegion(final ShipImage image, final VsShipVoxelCache.ShipVoxels voxels,
        final ShipDispatch dispatch, final VsShipEmitterList emitters,
        final VsShipOccluderList occluders, final int shipIndex) {

        final Quaterniondc rotation = image.shipToWorld().getNormalizedRotation(scratchRotation);
        final float qx = (float) rotation.x();
        final float qy = (float) rotation.y();
        final float qz = (float) rotation.z();
        final float qw = (float) rotation.w();

        final Matrix3f m = dispatch.rotation;
        final double originX = dispatch.originX;
        final double originY = dispatch.originY;
        final double originZ = dispatch.originZ;

        // The voxels are walked for these two lists alone, so once neither can take more the rest of the ship is skipped:
        // the occluder list holds 1024 voxels in all, and walking every block of every large ship each frame for it was
        // most of the render thread's time.
        final long base = voxels.pointer();
        final boolean cut = image.isCut();
        for (int i = 0; i < voxels.count() && (emitters != null || !occluders.isFull()); i++) {
            final long entry = base + (long) i * VsShipVoxelCache.BYTES_PER_VOXEL;
            final int word0 = MemoryUtil.memGetInt(entry);
            final int word1 = MemoryUtil.memGetInt(entry + 4);
            final float dx = word0 & 0xFFFF;
            final float dy = (word0 >>> 16) & 0xFFFF;
            final float dz = word1 & 0xFFFF;
            final int light = (word1 >>> 16) & 0xFF;
            final boolean castsAo = (word1 & VsShipVoxelCache.AO_OCCLUDER_BIT) != 0;

            final double wx = m.m00 * dx + m.m10 * dy + m.m20 * dz + originX;
            final double wy = m.m01 * dx + m.m11 * dy + m.m21 * dz + originY;
            final double wz = m.m02 * dx + m.m12 * dy + m.m22 * dz + originZ;

            if (cut && !image.keeps(wx, wy, wz)) continue;
            if (castsAo) {
                occluders.appendOccluder(wx, wy, wz, shipIndex, qx, qy, qz, qw);
            }
            if (light > 0 && emitters != null) emitters.appendEmitter(wx, wy, wz, light, qx, qy, qz, qw);
        }

        // The flood now starts at the ship's EXIT CELLS, which sit on its outer surface rather than at
        // its emitters, so the region has to be grown from the hull outward. Expanding the render AABB
        // by the brightest exit level covers every cell any of them can reach.
        final AABBdc renderAabb = image.bounds();
        // A hull blocks world light within vanilla's full reach of it, lit or not.
        if (renderAabb == null || (voxels.exitCount() == 0 && !worldChannel)) {
            return;
        }
        // Reach plus a margin. Sized to the reach exactly, the tracked region ends where the flood
        // still holds a level or two, and the shaders read "no section here" as a hard zero -- so the
        // region's own edge became a visible straight line sweeping across the ground as the ship
        // moved. The margin pushes the boundary out to where the flood is genuinely 0, making the cut
        // invisible instead of merely small.
        final int reach = (worldChannel ? MAX_LIGHT_LEVEL : Math.min(voxels.maxExitLevel(), MAX_LIGHT_LEVEL))
            + FLOOD_REGION_MARGIN;
        final double floodMinX = renderAabb.minX() - reach;
        final double floodMinY = renderAabb.minY() - reach;
        final double floodMinZ = renderAabb.minZ() - reach;
        final double floodMaxX = renderAabb.maxX() + reach;
        final double floodMaxY = renderAabb.maxY() + reach;
        final double floodMaxZ = renderAabb.maxZ() + reach;

        floodRegions.add(floodMinX);
        floodRegions.add(floodMinY);
        floodRegions.add(floodMinZ);
        floodRegions.add(floodMaxX);
        floodRegions.add(floodMaxY);
        floodRegions.add(floodMaxZ);

        VsShipLightStorage.addSections(bounds, floodMinX, floodMinY, floodMinZ, floodMaxX, floodMaxY, floodMaxZ);
    }

    /** Fills slotPositions: first the sections to flood, those kept from before among them, then the columns'. */
    private void listActiveSections(final VsWorldFromShipLightStorage storage) {
        sections = storage.fillActiveSlotPositions(slotPositions);
        final IntArrayList others = new IntArrayList();
        int kept = 0;
        for (int i = 0; i < sections; i++) {
            final int slot = slotPositions.getInt(i * 4), x = slotPositions.getInt(i * 4 + 1),
                y = slotPositions.getInt(i * 4 + 2), z = slotPositions.getInt(i * 4 + 3);
            if (storage.isRequested(x, y, z) && !flooded.contains(net.minecraft.core.SectionPos.asLong(x, y, z))) {
                others.add(slot);
                others.add(x);
                others.add(y);
                others.add(z);
                continue;
            }
            slotPositions.set(kept * 4, slot);
            slotPositions.set(kept * 4 + 1, x);
            slotPositions.set(kept * 4 + 2, y);
            slotPositions.set(kept * 4 + 3, z);
            kept++;
        }
        slotPositions.size(kept * 4);
        slotPositions.addAll(others);
        activeSections = kept;
    }

    private void fillCuts(final ShipImage image, final ShipDispatch dispatch) {
        final var planes = image.planes();
        if (planes.size() > MAX_CUTS && !warnedOfCuts) {
            warnedOfCuts = true;
            LoggerFactory.getLogger("VS2").error("A ship is cut by {} portals at once; its light and shadow in the world "
                + "only follow {} of them", planes.size(), MAX_CUTS);
        }
        dispatch.cutCount = Math.min(planes.size(), MAX_CUTS);
        if (dispatch.cutCount == 0) return;
        dispatch.cuts = new float[dispatch.cutCount * 4];
        for (int i = 0; i < dispatch.cutCount; i++) {
            final var plane = planes.get(i);
            dispatch.cuts[i * 4] = (float) plane.x();
            dispatch.cuts[i * 4 + 1] = (float) plane.y();
            dispatch.cuts[i * 4 + 2] = (float) plane.z();
            dispatch.cuts[i * 4 + 3] = (float) (plane.w()
                + plane.x() * renderOriginX + plane.y() * renderOriginY + plane.z() * renderOriginZ);
        }
    }

    private static void setCuts(final VsComputeProgram program, final ShipDispatch dispatch) {
        program.set("u_CutCount", dispatch.cutCount);
        program.setVec4s("u_Cuts", dispatch.cuts, dispatch.cutCount);
    }

    private static void fillRotation(final Matrix4dc shipToWorld, final Matrix3f out) {
        out.set(
            (float) shipToWorld.m00(), (float) shipToWorld.m01(), (float) shipToWorld.m02(),
            (float) shipToWorld.m10(), (float) shipToWorld.m11(), (float) shipToWorld.m12(),
            (float) shipToWorld.m20(), (float) shipToWorld.m21(), (float) shipToWorld.m22());
    }

    /** GPU half of the frame. Must run after the world light storage has been uploaded. */
    public void dispatch(final VsWorldFromShipLightStorage storage,
        final VsShipLightStorage worldLight) {
        if (BENCH == 1) {
            readyToDispatch = false;
            return;
        }
        if (!readyToDispatch || !ensurePrograms()) {
            readyToDispatch = false;
            if (programsFailed) {
                gridValid = false;
            }
            return;
        }
        readyToDispatch = false;

        // Ships at rest under light that does not change: the last frame's result is this one's.
        final long now = stateOf(storage, worldLight);
        if (now == dispatchedState && gridValid) return;
        dispatchedState = now;

        saveBindings();
        shade.update(storage.sectionsBufferId(), storage.gpuTail(), storage.gpuGeneration());
        bind(BIND_OCCL, occlBuffer);
        bind(BIND_SOLID, solidBuffer);
        bind(BIND_LUT, storage.lutBufferId());
        bind(BIND_SECTIONS, storage.sectionsBufferId());
        bind(BIND_WORLD_LUT, worldLight.lutBufferId());
        bind(BIND_WORLD_SECTIONS, worldLight.sectionsBufferId());
        bind(BIND_SLOT_POS, slotPosBuffer);
        bind(BIND_VOXELS, voxelBuffer);
        bind(BIND_LIGHT_SRC, lightABuffer);
        bind(BIND_LIGHT_DST, lightBBuffer);

        if (activeSections > 0) {
            clearProgram.bind();
            clearProgram.set("u_ActiveCount", activeSections);
            clearProgram.dispatch(activeSections * CORE_VOXELS);
            barrier();
            sweep();
            packProgram.bind();
            packProgram.set("u_ActiveCount", activeSections);
            packProgram.set("u_ListStart", sections);
            packProgram.set("u_WorldChannel", worldChannel ? 1 : 0);
            packProgram.dispatch(activeSections * SECTION_SIZE_INTS);
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        }
        writeLists(storage);
        gridValid = true;

        VsComputeProgram.unbind();
        // The packed sections are sampled as a buffer texture by the chunk shaders later this frame.
        GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT);

        restoreBindings();
    }

    private long dispatchedState;

    /** A hash of everything the passes read. */
    private long stateOf(final VsWorldFromShipLightStorage storage, final VsShipLightStorage worldLight) {
        long state = 1469598103934665603L;
        final long[] parts = {System.identityHashCode(storage), storage.gpuGeneration(), storage.gpuTail(),
            System.identityHashCode(worldLight), worldLight.revision(), voxelRevision, floodIterations, activeSections, sections,
            worldChannel ? 1 : 0, shade.state()};
        for (final long part : parts) state = (state ^ part) * 1099511628211L;
        for (int i = 0; i < slotPositions.size(); i++) state = (state ^ slotPositions.getInt(i)) * 1099511628211L;
        for (final ShipDispatch dispatch : dispatches) {
            final Matrix3f m = dispatch.rotation;
            final double[] ship = {dispatch.originX, dispatch.originY, dispatch.originZ, m.m00, m.m01, m.m02, m.m10, m.m11, m.m12,
                m.m20, m.m21, m.m22};
            for (final double part : ship) state = (state ^ Double.doubleToRawLongBits(part)) * 1099511628211L;
            state = (state ^ dispatch.voxelCount ^ (long) dispatch.exitCount << 32) * 1099511628211L;
            for (int i = 0; i < dispatch.cutCount * 4; i++) {
                // From the render origin; the plane's direction and its distance from the ship are what counts.
                state = (state ^ Float.floatToRawIntBits(dispatch.cuts[i])) * 1099511628211L;
            }
        }
        return state;
    }

    /** Writes the sections that only list ships, those whose list is not in the buffer yet. */
    private void writeLists(final VsWorldFromShipLightStorage storage) {
        if (listedInto != storage.gpuGeneration()) {
            listedInto = storage.gpuGeneration();
            wasListing.clear();
        }
        listing.clear();
        final int each = VsShipShade.SHIPS_PER_SECTION;
        if (listed.length < storage.gpuSlots() * each) listed = java.util.Arrays.copyOf(listed, storage.gpuSlots() * each);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, storage.sectionsBufferId());
        for (int i = activeSections; i < sections; i++) {
            final int slot = slotPositions.getInt(i * 4);
            final long at = (long) slot * VsWorldFromShipLightStorage.SECTION_SIZE_BYTES;
            boolean same = wasListing.get(slot);
            if (!same) {
                GL43.glClearBufferSubData(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, at, VsWorldFromShipLightStorage.SECTION_SIZE_BYTES,
                    GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (java.nio.ByteBuffer) null);
            }
            for (int k = 0; k < each; k++) {
                final int ship = slotPositions.getInt(sections * 4 + i * each + k);
                same &= listed[slot * each + k] == ship;
                listed[slot * each + k] = ship;
            }
            if (!same) {
                try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
                    GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER, at + VsWorldFromShipLightStorage.SHIPS_START_BYTES,
                        stack.mallocInt(each).put(listed, slot * each, each).flip());
                }
            }
            listing.set(slot);
        }
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        wasListing.clear();
        wasListing.or(listing);
    }

    /** The flood itself: terrain, hulls and light sources in, and the sweeps. Leaves the result bound as the source of light. */
    private void sweep() {
        bakeProgram.bind();
        bakeProgram.set("u_ActiveCount", activeSections);
        bakeProgram.dispatch(activeSections * CORE_VOXELS);
        barrier();

        stampProgram.bind();
        stampProgram.set("u_RenderOrigin", renderOriginX, renderOriginY, renderOriginZ);
        for (final ShipDispatch dispatch : dispatches) {
            stampProgram.setMatrix3("u_Rot", dispatch.rotation);
            stampProgram.set("u_PosRel", dispatch.posRelX, dispatch.posRelY, dispatch.posRelZ);
            stampProgram.set("u_FirstVoxel", dispatch.firstVoxel);
            stampProgram.set("u_VoxelCount", dispatch.voxelCount);
            setCuts(stampProgram, dispatch);
            stampProgram.dispatch(dispatch.voxelCount);
        }
        barrier();

        // Seeds go in only once every solid bit above is visible, so a seed can refuse to land inside
        // a wall. Merging this back into the stamp would reintroduce the leak it exists to prevent:
        // within one dispatch the wall a seed needs to test may not be written yet.
        seedProgram.bind();
        seedProgram.set("u_RenderOrigin", renderOriginX, renderOriginY, renderOriginZ);
        for (final ShipDispatch dispatch : dispatches) {
            seedProgram.setMatrix3("u_Rot", dispatch.rotation);
            seedProgram.set("u_PosRel", dispatch.posRelX, dispatch.posRelY, dispatch.posRelZ);
            seedProgram.set("u_FirstVoxel", dispatch.firstExit);
            seedProgram.set("u_VoxelCount", dispatch.exitCount);
            setCuts(seedProgram, dispatch);
            if (dispatch.exitCount > 0) {
                seedProgram.dispatch(dispatch.exitCount);
            }
        }
        barrier();

        // World block light and sky light, as vanilla has them, seeded into their lanes for the sweeps to
        // re-propagate with the ships in the way: direct sky down each column first (vs_light_sky_column.comp),
        // then block-light sources and the region's edges (vs_light_world_seed.comp). After the ship seeds, which
        // leave both lanes empty.
        if (worldChannel) {
            skyColumnProgram.bind();
            skyColumnProgram.set("u_ActiveCount", activeSections);
            skyColumnProgram.dispatch(activeSections * 256);
            barrier();
            worldSeedProgram.bind();
            worldSeedProgram.set("u_ActiveCount", activeSections);
            worldSeedProgram.dispatch(activeSections * CORE_VOXELS);
            barrier();
        }

        // Ping-pong: each sweep reads whatever is bound at BIND_LIGHT_SRC and writes BIND_LIGHT_DST,
        // so the two swap every iteration and the last write is re-bound as the source for the pack.
        final int sweeps = BENCH == 2 ? 0 : floodIterations;
        boolean resultInA = true;
        floodProgram.bind();
        floodProgram.set("u_ActiveCount", activeSections);
        floodProgram.set("u_Lamps", dispatches.stream().anyMatch(dispatch -> dispatch.exitCount > 0) ? 1 : 0);
        for (int i = 0; i < sweeps; i++) {
            bind(BIND_LIGHT_SRC, resultInA ? lightABuffer : lightBBuffer);
            bind(BIND_LIGHT_DST, resultInA ? lightBBuffer : lightABuffer);
            floodProgram.dispatch(activeSections * CORE_VOXELS);
            barrier();
            resultInA = !resultInA;
        }
        bind(BIND_LIGHT_SRC, resultInA ? lightABuffer : lightBBuffer);
    }

    /**
     * GlStateManager doesn't track SSBO binding points, and the binding points this borrows are
     * shared with everyone: a shader pack under Iris binds its own SSBOs to them once, when its
     * pipeline is built, and never again (Eclipse keeps its exposure and sky state at 4 and 5). So
     * whatever was bound before the flood -- nothing, for Sodium -- is put back exactly as it was,
     * rather than left bound or zeroed; zeroing them blacked out such packs whenever a ship was
     * loaded.
     */
    private void saveBindings() {
        for (int i = 0; i < BIND_COUNT; i++) {
            savedBuffer[i] = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, i);
            savedOffset[i] = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, i);
            savedSize[i] = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, i);
        }
        savedGeneric = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
    }

    private void restoreBindings() {
        for (int i = 0; i < BIND_COUNT; i++) {
            if (savedBuffer[i] != 0 && savedSize[i] > 0) {
                GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, i, savedBuffer[i], savedOffset[i],
                    savedSize[i]);
            } else {
                bind(i, savedBuffer[i]);
            }
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedGeneric);
    }

    private static void barrier() {
        GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
    }

    private static void bind(final int index, final int buffer) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, buffer);
    }

    private boolean ensurePrograms() {
        if (programsFailed) {
            return false;
        }
        if (clearProgram != null) {
            return true;
        }
        try {
            clearProgram = VsComputeProgram.load("vs_light_clear.comp");
            bakeProgram = VsComputeProgram.load("vs_light_bake_world.comp");
            stampProgram = VsComputeProgram.load("vs_light_stamp.comp");
            seedProgram = VsComputeProgram.load("vs_light_seed.comp");
            worldSeedProgram = VsComputeProgram.load("vs_light_world_seed.comp");
            skyColumnProgram = VsComputeProgram.load("vs_light_sky_column.comp");
            floodProgram = VsComputeProgram.load("vs_light_flood.comp");
            packProgram = VsComputeProgram.load("vs_light_pack.comp");
            return true;
        } catch (final RuntimeException e) {
            programsFailed = true;
            deletePrograms();
            LoggerFactory.getLogger("VS2").error(
                "Failed to build the GPU dynamic-light compute programs; falling back to the CPU "
                    + "flood", e);
            return false;
        }
    }

    /** Sizes the per-slot working buffers to {@code slots}; see {@link VsWorldFromShipLightStorage#gpuSlots}. */
    private void ensureWorkingBuffers(final int slots) {
        final int lightBytes = slots * CORE_VOXELS * 4;
        final int occlusionBytes = lightBytes * OCCL_STRIDE;
        final int bitmapBytes = slots * CORE_SOLID_INTS * 4;
        lightABuffer = ensureBuffer(lightABuffer, lightABytes, lightBytes);
        lightABytes = lightBytes;
        lightBBuffer = ensureBuffer(lightBBuffer, lightBBytes, lightBytes);
        lightBBytes = lightBytes;
        occlBuffer = ensureBuffer(occlBuffer, occlBytes, occlusionBytes);
        occlBytes = occlusionBytes;
        solidBuffer = ensureBuffer(solidBuffer, solidBytes, bitmapBytes);
        solidBytes = bitmapBytes;
    }

    private static int ensureBuffer(int buffer, final int currentBytes, final int neededBytes) {
        if (buffer != 0 && currentBytes == neededBytes) {
            return buffer;
        }
        if (buffer == 0) {
            buffer = GL15.glGenBuffers();
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
        GL15.nglBufferData(GL43.GL_SHADER_STORAGE_BUFFER, neededBytes, MemoryUtil.NULL,
            GL15.GL_DYNAMIC_DRAW);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        return buffer;
    }

    private void uploadSlotPositions() {
        final int bytes = slotPositions.size() * 4;
        final long staging = ensureStaging(bytes);
        for (int i = 0; i < slotPositions.size(); i++) {
            MemoryUtil.memPutInt(staging + (long) i * 4, slotPositions.getInt(i));
        }
        if (slotPosBuffer == 0) {
            slotPosBuffer = GL15.glGenBuffers();
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, slotPosBuffer);
        if (slotPosBytes != bytes) {
            GL15.nglBufferData(GL43.GL_SHADER_STORAGE_BUFFER, bytes, staging, GL15.GL_DYNAMIC_DRAW);
            slotPosBytes = bytes;
        } else {
            GL15.nglBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, bytes, staging);
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
    }

    /**
     * Repacks and re-uploads the concatenated ship voxel arena. Ship voxel lists are static, so this
     * only runs when the contributing ship set or one of their block layouts changed — the signature
     * covers the first, the cache's revision the second.
     */
    private void uploadVoxels(final int totalVoxels, final int totalExits, final long signature) {
        final int bytes = (totalVoxels + totalExits) * VsShipVoxelCache.BYTES_PER_VOXEL;
        final long combined = signature * 31L + voxelRevision;
        if (combined == uploadedVoxelSignature && voxelBytes == bytes) {
            return;
        }
        uploadedVoxelSignature = combined;

        final long staging = ensureStaging(bytes);
        for (final ShipDispatch dispatch : dispatches) {
            MemoryUtil.memCopy(dispatch.sourcePtr,
                staging + (long) dispatch.firstVoxel * VsShipVoxelCache.BYTES_PER_VOXEL,
                (long) dispatch.voxelCount * VsShipVoxelCache.BYTES_PER_VOXEL);
            // Exit cells share the packing, so they ride in the tail of the same buffer.
            MemoryUtil.memCopy(dispatch.exitSourcePtr,
                staging + (long) dispatch.firstExit * VsShipVoxelCache.BYTES_PER_VOXEL,
                (long) dispatch.exitCount * VsShipVoxelCache.BYTES_PER_VOXEL);
        }

        if (voxelBuffer == 0) {
            voxelBuffer = GL15.glGenBuffers();
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, voxelBuffer);
        GL15.nglBufferData(GL43.GL_SHADER_STORAGE_BUFFER, bytes, staging, GL15.GL_DYNAMIC_DRAW);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        voxelBytes = bytes;
    }

    private long ensureStaging(final long bytes) {
        if (stagingBytes < bytes) {
            stagingPtr = MemoryUtil.nmemRealloc(stagingPtr, bytes);
            stagingBytes = bytes;
        }
        return stagingPtr;
    }

    private void deletePrograms() {
        if (clearProgram != null) clearProgram.delete();
        if (bakeProgram != null) bakeProgram.delete();
        if (stampProgram != null) stampProgram.delete();
        if (seedProgram != null) seedProgram.delete();
        if (worldSeedProgram != null) worldSeedProgram.delete();
        if (skyColumnProgram != null) skyColumnProgram.delete();
        if (floodProgram != null) floodProgram.delete();
        if (packProgram != null) packProgram.delete();
        clearProgram = null;
        bakeProgram = null;
        stampProgram = null;
        seedProgram = null;
        worldSeedProgram = null;
        skyColumnProgram = null;
        floodProgram = null;
        packProgram = null;
    }

    public void delete() {
        gridValid = false;
        shade.delete();
        deletePrograms();
        for (final int buffer : new int[] {lightABuffer, lightBBuffer, occlBuffer, solidBuffer,
            slotPosBuffer, voxelBuffer}) {
            if (buffer != 0) {
                GL15.glDeleteBuffers(buffer);
            }
        }
        lightABuffer = 0;
        lightBBuffer = 0;
        occlBuffer = 0;
        solidBuffer = 0;
        slotPosBuffer = 0;
        voxelBuffer = 0;
        lightABytes = 0;
        lightBBytes = 0;
        occlBytes = 0;
        solidBytes = 0;
        slotPosBytes = 0;
        voxelBytes = 0;
        if (stagingPtr != 0L) {
            MemoryUtil.nmemFree(stagingPtr);
            stagingPtr = 0L;
            stagingBytes = 0L;
        }
        uploadedVoxelSignature = Long.MIN_VALUE;
        readyToDispatch = false;
        programsFailed = false;
    }
}
