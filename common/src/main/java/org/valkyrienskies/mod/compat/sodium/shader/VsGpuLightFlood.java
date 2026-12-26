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
 * <p>The CPU keeps only the work that is genuinely cheap: keeping each ship's voxels cached
 * (see {@link VsShipVoxelCache}), handing them on for ship AO ({@link VsShipOccluderList}) and the ships' own light
 * ({@link VsShipShade}), allocating the sections the flood will touch, and handing the ship transforms over as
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
    private boolean withoutFlood;

    /*
     * A flood of more than VsShipBudget.sweeps is spread over some frames and shows when it is done, up to the frames it took
     * behind the ships. What ships themselves make of the light is worked out every frame all the same (VsShipShade); the
     * flood has only what else is in the way. That of a few ships takes no longer than a frame.
     */
    /** When a flood last began; see {@link VsShipBudget#FLOOD_EVERY_NANOS}. */
    private long floodedAt = System.nanoTime() - 1_000_000_000L;
    private boolean holding;

    /** Whether a flood has begun that is not done, how many of its sweeps are, and what it began with. */
    private boolean flooding;
    private int sweepsDone, sweepsInAll;
    private boolean floodOfWorld;
    private long flooded = Long.MIN_VALUE;
    /** The {@link VsWorldFromShipLightStorage#gpuGeneration} that has a finished flood in it. */
    private int floodedInto = -1;
    /** Sections as last flooded or about to be, for those that are new to be emptied; section by slot. */
    private final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap sectionBySlot = new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();
    private final IntArrayList newSlots = new IntArrayList();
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
        int shipIndex;
        VsShipShade.Place place;
        /** The world box of its image, and the sections around it that its light and shade reach: six ints as in bounds. */
        AABBdc box;
        final int[] reaches = new int[6];
        int reach;
        double distance;
        /** Whether any of it is where the flood is. */
        boolean stamped;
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
     * CPU half of the frame: refresh the ship voxel caches, rebuild the occluder list,
     * allocate the sections the flood needs, and stage everything the compute passes will read.
     */
    public void prepare(final ClientLevel level, final Iterable<ClientShip> ships,
        final Predicate<AABBdc> filter, final VsShipVoxelCache voxelCache,
        final VsWorldFromShipLightStorage storage, final VsShipOccluderList occluders) {
        readyToDispatch = false;
        dispatches.clear();
        worldChannel = VSGameConfig.CLIENT.getShipsBlockWorldLight();
        withoutFlood = !VSGameConfig.CLIENT.getGpuDynamicLightFlood();

        storage.setGpuMode(true);
        voxelCache.beginFrame();
        shade.begin();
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
                    if (voxels == null) {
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
                final int shipIndex = firstIndex + image.index();
                occluders.add(ship.getId(), shipIndex, image, voxels);
                if (voxels.count() == 0) continue;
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
                dispatch.shipIndex = shipIndex;
                dispatch.place = new VsShipShade.Place(ship.getId(), image.index());
                dispatch.box = box;
                dispatch.reach = (worldChannel ? MAX_LIGHT_LEVEL : Math.min(voxels.maxExitLevel(), MAX_LIGHT_LEVEL))
                    + FLOOD_REGION_MARGIN;
                fillCuts(image, dispatch);
                dispatches.add(dispatch);
                shade.add(ship.getId(), shipIndex, image, voxels, worldChannel);
            }
        }

        // Exactly the light's own reach: the flood is the light now, not a mask that has to outrun a
        // second field, so there is nothing to overshoot and every extra sweep is wasted frame time.
        floodIterations = Math.max(0, Math.min(maxLight, MAX_LIGHT_LEVEL) - 1);
        // World light reaches as far as vanilla's does, which the sweeps have to cover whatever the ships carry.
        if (worldChannel) floodIterations = Math.max(floodIterations, MAX_LIGHT_LEVEL - 1);

        voxelRevision = voxelCache.revision();
        voxelCache.pruneUnused();
        shade.fade(camera.x, camera.y, camera.z);
        shade.findAlone(level);
        // While a flood is under way its sections and what it began with stay.
        if (storage != lastStorage || withoutFlood || worldChannel != floodOfWorld) flooding = false;
        // Nor is another begun right after the last.
        holding = flooding || storage == lastStorage && storage.gpuGeneration() == floodedInto
            && System.nanoTime() - floodedAt < VsShipBudget.floodEveryNanos && !withoutFlood && worldChannel == floodOfWorld;
        if (!holding) chooseFlooded(camera);
        markStamped();
        shade.setFlooded(shares);

        // The sections are only gone through again when a ship reaches into new ones or out of old ones.
        if (holding) {
            // Not now.
        } else if (storage != lastStorage || !bounds.equals(lastBounds)) {
            lastStorage = storage;
            lastBounds.clear();
            lastBounds.addAll(bounds);
            storage.beginFrame();
            for (int i = 0; i < bounds.size(); i += 6) storage.ensureSections(bounds, i);
            storage.pruneUnused();
            listSections(storage);
        } else if (storage.hasLingeringSections()) {
            // The ships are where they were, but sections they have left still count down to going.
            storage.pruneUnused();
            listSections(storage);
        }

        storage.uploadForGpu(shade.layOut());
        if (shade.isEmpty()) {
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
        uploadSlotPositions();
        if (activeSections > 0) ensureWorkingBuffers(storage.gpuSlots());
        readyToDispatch = true;
    }

    private void listSections(final VsWorldFromShipLightStorage storage) {
        activeSections = storage.fillActiveSlotPositions(slotPositions);
        final it.unimi.dsi.fastutil.ints.IntOpenHashSet slots = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
        for (int i = 0; i < activeSections * 4; i += 4) {
            final int slot = slotPositions.getInt(i);
            final long section = net.minecraft.core.SectionPos.asLong(slotPositions.getInt(i + 1), slotPositions.getInt(i + 2),
                slotPositions.getInt(i + 3));
            slots.add(slot);
            // A slot's section before last may still be in it.
            if (!sectionBySlot.containsKey(slot) || sectionBySlot.get(slot) != section) newSlots.add(slot);
            sectionBySlot.put(slot, section);
        }
        sectionBySlot.keySet().retainAll(slots);
    }

    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet wanted = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    /**
     * Picks the ships the flood is for and lists the sections they reach in bounds. One with nothing of the world and no
     * other ship near has no need of it. With more than the flood has sections for it is for those nearest to the camera, and
     * the others have what they make of the light by themselves (VsShipShade); from the one to the other goes gradually, by
     * VsShipBudget.
     */
    private void chooseFlooded(final Vec3 camera) {
        bounds.clear();
        floodRegions.clear();
        shares.clear();
        final List<ShipDispatch> asking = new ArrayList<>();
        wanted.clear();
        asked.clear();
        for (final ShipDispatch dispatch : dispatches) {
            // A hull blocks world light within vanilla's full reach of it, lit or not.
            if (withoutFlood || dispatch.exitCount == 0 && !worldChannel || !shade.wantsFlood(dispatch.shipIndex)) continue;
            // Sized to the light's reach: past that the flood is zero anyway.
            final double reach = dispatch.reach;
            final AABBdc box = dispatch.box;
            final int[] to = dispatch.reaches;
            to[0] = (int) Math.floor(box.minX() - reach - 1.0) >> 4;
            to[1] = (int) Math.floor(box.minY() - reach - 1.0) >> 4;
            to[2] = (int) Math.floor(box.minZ() - reach - 1.0) >> 4;
            to[3] = (int) Math.floor(box.maxX() + reach + 1.0) >> 4;
            to[4] = (int) Math.floor(box.maxY() + reach + 1.0) >> 4;
            to[5] = (int) Math.floor(box.maxZ() + reach + 1.0) >> 4;
            asking.add(dispatch);
            for (final int section : to) asked.add(section);
        }
        // Mostly no ship has got to another section, and they all fit as before.
        final boolean asBefore = allFit == VsShipBudget.sections && asked.equals(lastAsked);
        for (int i = 0; !asBefore && i < asking.size() && wanted.size() <= VsShipBudget.sections; i++) want(asking.get(i));
        final boolean all = asBefore || wanted.size() <= VsShipBudget.sections;
        allFit = all ? VsShipBudget.sections : -1L;
        lastAsked.clear();
        lastAsked.addAll(asked);
        if (!all) {
            for (final ShipDispatch dispatch : asking) {
                final AABBdc box = dispatch.box;
                dispatch.distance = VsShipBudget.distance(camera.x, camera.y, camera.z, box.minX(), box.minY(), box.minZ(),
                    box.maxX(), box.maxY(), box.maxZ());
            }
            asking.sort(java.util.Comparator.comparingDouble(dispatch -> dispatch.distance));
            wanted.clear();
            final VsShipBudget budget = new VsShipBudget(VsShipBudget.sections);
            for (final ShipDispatch dispatch : asking) {
                final int before = wanted.size();
                // What is past the limit need not be counted to the last.
                if (before <= VsShipBudget.sections) want(dispatch);
                budget.add(dispatch.distance, wanted.size() - before);
            }
            budget.settle();
            for (final ShipDispatch dispatch : asking) shares.put(dispatch.place, budget.share(dispatch.distance));
        } else {
            for (final ShipDispatch dispatch : asking) shares.put(dispatch.place, 1.0f);
        }
        wanted.clear();
        for (final ShipDispatch dispatch : asking) {
            if (shares.getFloat(dispatch.place) <= 0.0f) continue;
            for (final int section : dispatch.reaches) bounds.add(section);
            final AABBdc box = dispatch.box;
            final double reach = dispatch.reach;
            floodRegions.add(box.minX() - reach);
            floodRegions.add(box.minY() - reach);
            floodRegions.add(box.minZ() - reach);
            floodRegions.add(box.maxX() + reach);
            floodRegions.add(box.maxY() + reach);
            floodRegions.add(box.maxZ() + reach);
        }
    }

    /** Marks the ships that are anywhere in the flood's sections: the hulls of those it is not for count there too. */
    private void markStamped() {
        for (final ShipDispatch dispatch : dispatches) {
            final AABBdc box = dispatch.box;
            for (int i = 0; i < bounds.size() && !dispatch.stamped; i += 6) {
                dispatch.stamped = box.maxX() + 1.0 >= bounds.getInt(i) << 4 && box.minX() - 1.0 <= (bounds.getInt(i + 3) + 1) << 4
                    && box.maxY() + 1.0 >= bounds.getInt(i + 1) << 4 && box.minY() - 1.0 <= (bounds.getInt(i + 4) + 1) << 4
                    && box.maxZ() + 1.0 >= bounds.getInt(i + 2) << 4 && box.minZ() - 1.0 <= (bounds.getInt(i + 5) + 1) << 4;
            }
        }
    }

    /** How much of each ship the flood has, 0 for one that it has not been asked about yet. */
    private final it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap<VsShipShade.Place> shares =
        new it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap<>();

    /** The sections each ship asks for, now and the last time, and the limit that all of those were within, or -1. */
    private final IntArrayList asked = new IntArrayList(), lastAsked = new IntArrayList();
    private long allFit = -1L;

    private void want(final ShipDispatch dispatch) {
        final int[] to = dispatch.reaches;
        for (int y = to[1]; y <= to[4]; y++) {
            for (int z = to[2]; z <= to[5]; z++) {
                for (int x = to[0]; x <= to[3]; x++) {
                    wanted.add(net.minecraft.core.SectionPos.asLong(x, y, z));
                    // One ship can reach as far as it likes.
                    if (wanted.size() > VsShipBudget.sections) return;
                }
            }
        }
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

        final boolean whole = storage.gpuGeneration() != floodedInto;
        if (whole) flooding = false;
        // Ships at rest under light that does not change: the last frame's result is this one's.
        final long now = stateOf(storage), wantedFlood = floodStateOf(storage, worldLight);
        final boolean moved = now != dispatchedState || !gridValid;
        if (!flooding && activeSections > 0 && (whole || wantedFlood != flooded && !holding)) {
            floodedAt = System.nanoTime();
            flooded = wantedFlood;
            flooding = true;
            sweepsDone = 0;
        } else if (!moved && !flooding) {
            if (TRACE) times.frame();
            return;
        }
        dispatchedState = now;

        saveBindings();
        if (TRACE) {
            times.begin();
            shade.times = times;
        }
        if (moved) shade.update(storage.sectionsBufferId(), storage.gpuTail(), storage.gpuInts(), storage.gpuGeneration());
        if (TRACE) times.step("rest of ships");
        if (flooding) flood(storage, worldLight, whole);
        if (activeSections == 0) {
            floodedInto = storage.gpuGeneration();
            flooded = Long.MIN_VALUE;
        }
        gridValid = true;

        VsComputeProgram.unbind();
        // The packed sections are sampled as a buffer texture by the chunk shaders later this frame.
        GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT);

        restoreBindings();
        if (TRACE) times.frame();
    }

    private final VsGpuTimes times = new VsGpuTimes();

    /** Takes the flood as far as it gets this frame, or with {@code whole}, for there is no other to show till then, to the end. */
    private void flood(final VsWorldFromShipLightStorage storage, final VsShipLightStorage worldLight, final boolean whole) {
        bind(BIND_OCCL, occlBuffer);
        bind(BIND_SOLID, solidBuffer);
        bind(BIND_LUT, storage.lutBufferId());
        bind(BIND_SECTIONS, storage.sectionsBufferId());
        bind(BIND_WORLD_LUT, worldLight.lutBufferId());
        bind(BIND_WORLD_SECTIONS, worldLight.sectionsBufferId());
        bind(BIND_SLOT_POS, slotPosBuffer);
        bind(BIND_VOXELS, voxelBuffer);
        if (sweepsDone == 0) {
            floodOfWorld = worldChannel;
            sweepsInAll = BENCH == 2 ? 0 : floodIterations;
            empty(storage);
            bind(BIND_LIGHT_SRC, lightABuffer);
            bind(BIND_LIGHT_DST, lightBBuffer);
            clearProgram.bind();
            clearProgram.set("u_ActiveCount", activeSections);
            clearProgram.dispatch(activeSections * CORE_VOXELS);
            barrier();
            seed();
            if (TRACE) times.step("seed");
        }

        // Ping-pong: each sweep reads whatever is bound at BIND_LIGHT_SRC and writes BIND_LIGHT_DST,
        // so the two swap every iteration and the last write is re-bound as the source for the pack.
        final int most = whole ? sweepsInAll : (int) Math.max(1L, VsShipBudget.sweeps / activeSections);
        final int until = Math.min(sweepsInAll, sweepsDone + most);
        floodProgram.bind();
        floodProgram.set("u_ActiveCount", activeSections);
        floodProgram.set("u_Lamps", floodHasLamps ? 1 : 0);
        for (; sweepsDone < until; sweepsDone++) {
            bind(BIND_LIGHT_SRC, sweepsDone % 2 == 0 ? lightABuffer : lightBBuffer);
            bind(BIND_LIGHT_DST, sweepsDone % 2 == 0 ? lightBBuffer : lightABuffer);
            floodProgram.dispatch(activeSections * CORE_VOXELS);
            barrier();
        }
        if (TRACE) times.step("sweep");
        if (sweepsDone < sweepsInAll) return;

        bind(BIND_LIGHT_SRC, sweepsDone % 2 == 0 ? lightABuffer : lightBBuffer);
        packProgram.bind();
        packProgram.set("u_ActiveCount", activeSections);
        packProgram.set("u_WorldChannel", floodOfWorld ? 1 : 0);
        packProgram.dispatch(activeSections * SECTION_SIZE_INTS);
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        if (TRACE) times.step("pack");
        flooding = false;
        floodedInto = storage.gpuGeneration();
    }

    /** Empties the sections that are new, in which there is still what was there before, until the flood gets to them. */
    private void empty(final VsWorldFromShipLightStorage storage) {
        if (!newSlots.isEmpty() && storage.gpuGeneration() == floodedInto) {
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, storage.sectionsBufferId());
            for (int i = 0; i < newSlots.size(); i++) {
                GL43.glClearBufferSubData(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI,
                    (long) newSlots.getInt(i) * VsWorldFromShipLightStorage.SECTION_SIZE_BYTES,
                    VsWorldFromShipLightStorage.SECTION_SIZE_BYTES, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (java.nio.ByteBuffer) null);
            }
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        }
        newSlots.clear();
    }

    private boolean floodHasLamps;

    private long dispatchedState;

    /** A hash of what the ships' own light and shade are made from. */
    private long stateOf(final VsWorldFromShipLightStorage storage) {
        long state = 1469598103934665603L;
        final long[] parts = {System.identityHashCode(storage), storage.gpuGeneration(), storage.gpuInts(), shade.state()};
        for (final long part : parts) state = (state ^ part) * 1099511628211L;
        for (final ShipDispatch dispatch : dispatches) state = stateOf(dispatch, state);
        return state;
    }

    /** A hash of everything the flood reads. */
    private long floodStateOf(final VsWorldFromShipLightStorage storage, final VsShipLightStorage worldLight) {
        long state = 1469598103934665603L;
        final long[] parts = {System.identityHashCode(storage), storage.gpuGeneration(), System.identityHashCode(worldLight),
            worldLight.revision(), voxelRevision, floodIterations, activeSections, worldChannel ? 1 : 0};
        for (final long part : parts) state = (state ^ part) * 1099511628211L;
        for (int i = 0; i < slotPositions.size(); i++) state = (state ^ slotPositions.getInt(i)) * 1099511628211L;
        for (final ShipDispatch dispatch : dispatches) if (dispatch.stamped) state = stateOf(dispatch, state);
        return state;
    }

    private static long stateOf(final ShipDispatch dispatch, final long before) {
        long state = before;
        final Matrix3f m = dispatch.rotation;
        final double[] ship = {dispatch.originX, dispatch.originY, dispatch.originZ, m.m00, m.m01, m.m02, m.m10, m.m11, m.m12,
            m.m20, m.m21, m.m22};
        for (final double part : ship) state = (state ^ Double.doubleToRawLongBits(part)) * 1099511628211L;
        state = (state ^ dispatch.voxelCount ^ (long) dispatch.exitCount << 32) * 1099511628211L;
        for (int i = 0; i < dispatch.cutCount * 4; i++) {
            // From the render origin; the plane's direction and its distance from the ship are what counts.
            state = (state ^ Float.floatToRawIntBits(dispatch.cuts[i])) * 1099511628211L;
        }
        return state;
    }

    /** Puts terrain, hulls and light sources in for the sweeps to start from. */
    private void seed() {
        floodHasLamps = dispatches.stream().anyMatch(dispatch -> dispatch.exitCount > 0);
        bakeProgram.bind();
        bakeProgram.set("u_ActiveCount", activeSections);
        bakeProgram.dispatch(activeSections * CORE_VOXELS);
        barrier();

        stampProgram.bind();
        stampProgram.set("u_RenderOrigin", renderOriginX, renderOriginY, renderOriginZ);
        for (final ShipDispatch dispatch : dispatches) {
            if (!dispatch.stamped) continue;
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
            if (!dispatch.stamped) continue;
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
        flooding = false;
        flooded = Long.MIN_VALUE;
        floodedInto = -1;
        lastStorage = null;
        sectionBySlot.clear();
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
