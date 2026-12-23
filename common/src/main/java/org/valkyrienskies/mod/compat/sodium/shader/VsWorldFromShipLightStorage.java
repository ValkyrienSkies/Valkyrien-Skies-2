package org.valkyrienskies.mod.compat.sodium.shader;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.BitSet;

import java.util.Set;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

import com.mojang.blaze3d.platform.GlStateManager;

import net.minecraft.core.BlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.primitives.AABBic;

import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.render.ShipImage;

/**
 * Stores ship voxels projected into the world's light grid for the inverse
 * lighting direction: ships occluding world sky-light below them and ship-
 * internal block-light emitters illuminating nearby world blocks.
 *
 * <p>Layout is identical to {@link VsShipLightStorage} — solid bitmap +
 * light bytes in 18^3 voxels per section — so the same shader sampling helpers
 * (vs_chunkCoordToSectionIndex, vs_isSolid, vs_lightAt) work with this
 * storage's textures swapped in for the buffer/LUT samplers.
 *
 * <p>Ship-space solid and emitter cells are cached until their geometry changes.
 * A new lighting frame projects those cells into world coordinates and rebuilds
 * the light sections. The caller can retain the result for unchanged frames.
 *
 * <p>Sky-light bits in the byte are unused (set to 0); only the block-light
 * nibble carries data (ship-internal emitters projected into world coords).
 * The solid bitmap is what gives sky occlusion — the world FSH reduces sky
 * light when a solid bit sits above the world fragment.
 */
public class VsWorldFromShipLightStorage {
    public static final int BLOCKS_PER_SECTION = 18 * 18 * 18; // 5832
    public static final int LIGHT_SIZE_BYTES = BLOCKS_PER_SECTION;
    public static final int SOLID_SIZE_BYTES = ((BLOCKS_PER_SECTION + 31) / 32) * 4; // 732
    public static final int SOLID_START_BYTES = 0;
    public static final int LIGHT_START_BYTES = SOLID_SIZE_BYTES;
    /**
     * One byte per voxel after the light bytes: how much WORLD block light, in 16ths of a level, ships take away
     * there -- vanilla's level less the level the GPU flood re-propagates with ship hulls in the way. Zero
     * wherever nothing blocks it, so a shader can always subtract it; the CPU path never writes it.
     */
    public static final int DEFICIT_START_BYTES = SOLID_SIZE_BYTES + LIGHT_SIZE_BYTES;
    public static final int DEFICIT_SIZE_BYTES = BLOCKS_PER_SECTION;
    /** The same for SKY light: vanilla's sky light less what reaches here with ship hulls in the way. */
    public static final int SKY_DEFICIT_START_BYTES = DEFICIT_START_BYTES + DEFICIT_SIZE_BYTES;
    /**
     * Ship hull coverage, 4 bits per voxel (0 = open, 15 = filled): how much of each cell ships occupy. Shaders weight
     * their deficit taps by how open each cell is, as they drop terrain taps, so a hull never stands in for the air
     * around it.
     */
    public static final int COVERAGE_START_BYTES = SKY_DEFICIT_START_BYTES + BLOCKS_PER_SECTION;
    public static final int COVERAGE_SIZE_BYTES = BLOCKS_PER_SECTION / 2;
    /** Then the ships that can shade the section: where VsShipShade put them in this buffer, 0 for none. */
    public static final int SHIPS_START_BYTES = COVERAGE_START_BYTES + COVERAGE_SIZE_BYTES;
    /** Then what hulls and terrain keep of ships' light, in levels, a nibble per block. */
    public static final int LOST_START_BYTES = SHIPS_START_BYTES + VsShipShade.SHIPS_PER_SECTION * 4;
    public static final int SECTION_SIZE_BYTES = LOST_START_BYTES + BLOCKS_PER_SECTION / 2; // 24108
    public static final int SECTION_SIZE_INTS = SECTION_SIZE_BYTES / 4;

    private static final int DEFAULT_CAPACITY = 64;
    private static final int INVALID = -1;
    /** Per-ship safety cap so a 1km cube ship can't lock up the meshing thread. */
    private static final int MAX_BLOCKS_PER_SHIP = 1 << 18; // 262144
    /** How far each ship emitter spreads into the world's block-light grid —
     *  bounded radius for the BFS. Vanilla MC's max is 15 (light decrements 1
     *  per block to 0). Bigger radius = more cells written per emitter
     *  (up to ~O(R^3)); 15 is the upper bound for visual parity with vanilla. */
    private static final int MAX_LIGHT_DILATION = 15;

    private final Long2IntMap section2Index = new Long2IntOpenHashMap();
    private final BitSet free = new BitSet();
    private final BitSet changed = new BitSet();
    private boolean lutDirty = true;

    private LongSet requestedThisFrame = new LongOpenHashSet();
    private long lastSectionPos;
    private int lastSectionIndex = INVALID;

    private long arenaPtr;
    private int capacity;

    private int sectionsBuffer = 0;
    private int sectionsTexture = 0;
    private int lutBuffer = 0;
    private int lutTexture = 0;
    private int currentSectionsByteSize = 0;

    private final LightLut lut = new LightLut();
    private final IntArrayList lutScratch = new IntArrayList();
    private ByteBuffer lutUploadBuf = null;

    /**
     * When set, the section arena is filled by the compute passes in {@link VsGpuLightFlood} rather
     * than by this class. Section allocation and the LUT still happen here — the GPU needs both to
     * find a section — but zeroing and uploading the CPU arena would be wasted work, so
     * {@link #ensureSection} skips them.
     */
    private boolean gpuMode = false;

    private final Vector3d scratchPos = new Vector3d();
    private final Quaterniond scratchQuat = new Quaterniond();
    private final BlockPos.MutableBlockPos scratchBlockPos = new BlockPos.MutableBlockPos();

    // False once a ship's blocks change, so an unchanged frame can't be reused.
    private boolean reusableUnchangedFrame = true;

    // Reusable BFS queue (parallel int arrays, cleared per emitter). Used to
    // flood block-light through the world's voxel grid while skipping cells
    // whose solid bit is set (ship walls block their own light).
    private final IntArrayList bfsX = new IntArrayList();
    private final IntArrayList bfsY = new IntArrayList();
    private final IntArrayList bfsZ = new IntArrayList();
    private final IntArrayList bfsL = new IntArrayList();
    // Per-ship emitter list — populated by pass 1, drained by pass 2 BFS.
    private final IntArrayList pendingEmitterX = new IntArrayList();
    private final IntArrayList pendingEmitterY = new IntArrayList();
    private final IntArrayList pendingEmitterZ = new IntArrayList();
    private final IntArrayList pendingEmitterL = new IntArrayList();
    /**
     * Whether each pending seed is its emitter's own cell, which markShipVoxels marks solid for a solid emitter such as
     * glowstone. That cell passes its light on even though it is solid; every other solid cell only takes light in.
     */
    private final it.unimi.dsi.fastutil.booleans.BooleanArrayList pendingEmitterHome =
        new it.unimi.dsi.fastutil.booleans.BooleanArrayList();
    /** Flood cells of {@link #pendingEmitterHome} seeds, by flood cell index; see floodEmittersTogether. */
    private final java.util.BitSet homeSeedCells = new java.util.BitSet();

    // Process the strongest queued light first. Each cell then needs at most one world read.
    private static final int MAX_FLOOD_CELLS = 1 << 20;
    private final IntArrayList[] lightQueues = new IntArrayList[MAX_LIGHT_DILATION + 1];
    private byte[] queuedLight = new byte[0];
    private int[] floodSections = new int[0];
    private LevelChunkSection[] worldSections = new LevelChunkSection[0];

    public VsWorldFromShipLightStorage() {
        capacity = DEFAULT_CAPACITY;
        section2Index.defaultReturnValue(INVALID);
        arenaPtr = MemoryUtil.nmemAlloc((long) capacity * SECTION_SIZE_BYTES);
        for (int i = 0; i < capacity; i++) {
            free.set(i);
        }
        for (int i = 1; i < lightQueues.length; i++) lightQueues[i] = new IntArrayList();
    }

    public void delete() {
        lastSectionIndex = INVALID;
        reusableUnchangedFrame = false;
        worldSections = new LevelChunkSection[0];
        if (arenaPtr != 0L) {
            MemoryUtil.nmemFree(arenaPtr);
            arenaPtr = 0L;
        }
        if (sectionsBuffer != 0) { GL15.glDeleteBuffers(sectionsBuffer); sectionsBuffer = 0; }
        if (lutBuffer != 0) { GL15.glDeleteBuffers(lutBuffer); lutBuffer = 0; }
        if (sectionsTexture != 0) { GL11.glDeleteTextures(sectionsTexture); sectionsTexture = 0; }
        if (lutTexture != 0) { GL11.glDeleteTextures(lutTexture); lutTexture = 0; }
    }

    /** Begin a fresh frame: forget which sections were touched last frame. */
    public void beginFrame() {
        lastSectionIndex = INVALID;
        requestedThisFrame.clear();
        reusableUnchangedFrame = true;
    }

    public boolean canReuseUnchangedFrame() {
        return reusableUnchangedFrame;
    }

    /** A ship's blocks changed. Its voxels are rescanned through {@link VsShipVoxelCache#invalidate}. */
    public void invalidateShipGeometry(final long shipId) {
        reusableUnchangedFrame = false;
    }

    /**
     * Projects the cached voxels one image of a ship has into the world grid: solid bits, trilinear occluder strength
     * and the emitter seeds the BFS starts from, plus the per-frame emitter and occluder lists.
     *
     * <p>Voxels come from {@link VsShipVoxelCache} rather than being rescanned here. The block scan
     * is the expensive half and a ship's blocks only change when someone edits them, so caching it
     * turns this into pure transform math — and it shares one correct traversal with the GPU path
     * instead of keeping a second, subtly different copy.
     */
    public void markShipVoxels(LevelAccessor level, ClientShip ship, ShipImage image, VsShipVoxelCache cache,
        VsShipEmitterList emitters, VsShipOccluderList occluders, int shipIndex) {
        final VsShipVoxelCache.ShipVoxels voxels = cache.get(level, ship);
        if (voxels == null || voxels.count() == 0) return;

        Matrix4dc shipToWorld = image.shipToWorld();
        shipToWorld.getNormalizedRotation(scratchQuat);
        final float qx = (float) scratchQuat.x;
        final float qy = (float) scratchQuat.y;
        final float qz = (float) scratchQuat.z;
        final float qw = (float) scratchQuat.w;

        final long base = voxels.pointer();
        for (int i = 0; i < voxels.count(); i++) {
            final long entry = base + (long) i * VsShipVoxelCache.BYTES_PER_VOXEL;
            final int word0 = MemoryUtil.memGetInt(entry);
            final int word1 = MemoryUtil.memGetInt(entry + 4);
            final int sx = voxels.minX() + (word0 & 0xFFFF);
            final int sy = voxels.minY() + ((word0 >>> 16) & 0xFFFF);
            final int sz = voxels.minZ() + (word1 & 0xFFFF);
            final int blockLight = (word1 >>> 16) & 0xFF;
            final boolean isSolid = ((word1 >>> 24) & 1) != 0;

            scratchPos.set(sx + 0.5, sy + 0.5, sz + 0.5);
            shipToWorld.transformPosition(scratchPos);
            double cwx = scratchPos.x;
            double cwy = scratchPos.y;
            double cwz = scratchPos.z;
            final boolean kept = image.keeps(cwx, cwy, cwz);
            if (!kept) {
                // The part of a block on this side of the cut still shades.
                if (isSolid) splatOccluderStrength(cwx, cwy, cwz, image);
                continue;
            }
            // +1e-4 bias absorbs FP rounding error from the ship-to-
            // world matrix multiply. A clean integer ship transform
            // can produce e.g. 9.99999998 instead of exactly 10.0,
            // and a naked floor() then puts the splat in cell 9
            // instead of 10 — visible as an AO shape that's offset
            // by one cell from where vanilla AO would render an
            // equivalent solid block. The bias is small enough to
            // not affect genuinely-at-half positions (10.5 ± epsilon
            // floors the same with or without it).
            int wx = (int) Math.floor(cwx + 1.0e-4);
            int wy = (int) Math.floor(cwy + 1.0e-4);
            int wz = (int) Math.floor(cwz + 1.0e-4);

            int idx = ensureSection(SectionPos.asLong(wx >> 4, wy >> 4, wz >> 4));

            // Voxel offset within the section's 18^3 grid (matches the
            // VsShipLightStorage layout: +1 to skip the leading border).
            int ix = (wx & 15) + 1;
            int iy = (wy & 15) + 1;
            int iz = (wz & 15) + 1;
            int voxelIdx = ix + iz * 18 + iy * 18 * 18;

            if (isSolid) {
                long secPtr = arenaPtr + (long) idx * SECTION_SIZE_BYTES;
                // Binary solid bit at center cell — used by the BFS
                // dilation as an opaque-block check (light propagation
                // stops on solid). Smoothness is handled separately
                // via the trilinear-splatted occluder strength below.
                long solidWordPtr = secPtr + SOLID_START_BYTES + (long)(voxelIdx >>> 5) * 4L;
                int existing = MemoryUtil.memGetInt(solidWordPtr);
                MemoryUtil.memPutInt(solidWordPtr, existing | (1 << (voxelIdx & 31)));
                // Trilinear splat the voxel's "1.0 occluder" across the
                // 8 world cells it overlaps. As the ship moves
                // sub-block, the weights redistribute smoothly —
                // shadow on the ground tracks the motion instead of
                // jumping at integer crossings.
                splatOccluderStrength(cwx, cwy, cwz, image);
            }
            if (occluders != null && (word1 & VsShipVoxelCache.AO_OCCLUDER_BIT) != 0) {
                occluders.appendOccluder(cwx, cwy, cwz, shipIndex, qx, qy, qz, qw);
            }
            if (blockLight > 0) {
                // Defer BFS dilation to pass 2 — solid bits for this
                // and every later voxel of the current ship aren't all
                // written yet, and we want the BFS to treat them as
                // occluders. Trilinear-splat the emitter source: for
                // each of the (up to) 8 cells the voxel overlaps,
                // queue an independent BFS source at full L. The BFS
                // dedupes via existing-light max-merge, so additional
                // seeds don't make things brighter — they just keep
                // the lit region tracking ship motion smoothly across
                // block boundaries. Without this the torch BFS source
                // sits at a single floor()'d cell and the lit region
                // jumps a full block whenever the ship's sub-block
                // position crosses an integer.
                splatEmitterSeeds(cwx, cwy, cwz, blockLight & 0xF);
                if (emitters != null) {
                    emitters.appendEmitter(cwx, cwy, cwz, blockLight, qx, qy, qz, qw);
                }
            }
        }
    }

    public void runQueuedBfs(LevelAccessor level) {
        if (!floodEmittersTogether(level)) {
            // Keep the old path for sources that span a very large area.
            for (int i = 0; i < pendingEmitterX.size(); i++) {
                bfsLight(level, pendingEmitterX.getInt(i), pendingEmitterY.getInt(i),
                    pendingEmitterZ.getInt(i), pendingEmitterL.getInt(i), pendingEmitterHome.getBoolean(i));
            }
        }
        pendingEmitterX.clear();
        pendingEmitterY.clear();
        pendingEmitterZ.clear();
        pendingEmitterL.clear();
        pendingEmitterHome.clear();
    }

    private boolean floodEmittersTogether(final LevelAccessor level) {
        if (pendingEmitterX.isEmpty()) return true;
        long minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        long maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = 0; i < pendingEmitterX.size(); i++) {
            final int radius = Math.min(pendingEmitterL.getInt(i), MAX_LIGHT_DILATION) - 1;
            if (radius < 0) continue;
            final long x = pendingEmitterX.getInt(i), y = pendingEmitterY.getInt(i), z = pendingEmitterZ.getInt(i);
            minX = Math.min(minX, x - radius); maxX = Math.max(maxX, x + radius);
            minY = Math.min(minY, y - radius); maxY = Math.max(maxY, y + radius);
            minZ = Math.min(minZ, z - radius); maxZ = Math.max(maxZ, z + radius);
        }
        if (maxX < minX) return true;
        if (minX < Integer.MIN_VALUE || minY < Integer.MIN_VALUE || minZ < Integer.MIN_VALUE
            || maxX > Integer.MAX_VALUE || maxY > Integer.MAX_VALUE || maxZ > Integer.MAX_VALUE) return false;
        final long width = maxX - minX + 1, height = maxY - minY + 1, depth = maxZ - minZ + 1;
        if (width > MAX_FLOOD_CELLS || height > MAX_FLOOD_CELLS || depth > MAX_FLOOD_CELLS
            || width * depth > MAX_FLOOD_CELLS || width * depth * height > MAX_FLOOD_CELLS) return false;
        final int cells = (int) (width * height * depth);
        if (queuedLight.length < cells) queuedLight = new byte[cells];
        else Arrays.fill(queuedLight, 0, cells, (byte) 0);
        for (int light = 1; light < lightQueues.length; light++) lightQueues[light].clear();
        homeSeedCells.clear();
        final int row = (int) width, layer = (int) (width * depth);
        final int sectionX = (int) minX >> 4, sectionY = (int) minY >> 4, sectionZ = (int) minZ >> 4;
        final int sectionRow = ((int) maxX >> 4) - sectionX + 1;
        final int sectionLayer = sectionRow * (((int) maxZ >> 4) - sectionZ + 1);
        final int sections = sectionLayer * (((int) maxY >> 4) - sectionY + 1);
        final boolean clientWorld = level instanceof ClientLevel;
        if (floodSections.length < sections) {
            floodSections = new int[sections];
            worldSections = new LevelChunkSection[sections];
        }
        Arrays.fill(worldSections, null);
        Arrays.fill(floodSections, 0, sections, -2);
        for (int i = 0; i < pendingEmitterX.size(); i++) {
            final int light = Math.min(pendingEmitterL.getInt(i), MAX_LIGHT_DILATION);
            if (light <= 0) continue;
            final int cell = (int) ((pendingEmitterX.getInt(i) - minX)
                + (pendingEmitterZ.getInt(i) - minZ) * row + (pendingEmitterY.getInt(i) - minY) * layer);
            queueLight(cell, light);
            if (pendingEmitterHome.getBoolean(i)) homeSeedCells.set(cell);
        }
        for (int light = MAX_LIGHT_DILATION; light > 0; light--) {
            final IntArrayList queue = lightQueues[light];
            for (int head = 0; head < queue.size(); head++) {
                final int cell = queue.getInt(head);
                if (queuedLight[cell] != light) continue;
                final int plane = cell / layer;
                final int inPlane = cell - plane * layer;
                final int localZ = inPlane / row;
                final int x = (int) minX + inPlane - localZ * row;
                final int y = (int) minY + plane;
                final int z = (int) minZ + localZ;
                final int localSection = ((x >> 4) - sectionX) + ((z >> 4) - sectionZ) * sectionRow
                    + ((y >> 4) - sectionY) * sectionLayer;
                final int voxel = (x & 15) + 1 + ((z & 15) + 1) * 18 + ((y & 15) + 1) * 18 * 18;
                int index = floodSections[localSection];
                if (index == -2) {
                    final long sectionPos = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
                    index = requestedThisFrame.contains(sectionPos) ? section2Index.get(sectionPos) : INVALID;
                    floodSections[localSection] = index;
                    // Check again for each flood. Block and chunk changes must take effect at once.
                    if (clientWorld) worldSections[localSection] = worldSection((ClientLevel) level, x, y, z);
                }
                if (index != INVALID) {
                    final long ptr = arenaPtr + (long) index * SECTION_SIZE_BYTES + LIGHT_START_BYTES + voxel;
                    if ((MemoryUtil.memGetByte(ptr) & 15) >= light) continue;
                }
                final LevelChunkSection worldSection = worldSections[localSection];
                if (clientWorld ? worldSection != null && worldSection.getBlockState(x & 15, y & 15, z & 15).canOcclude()
                    : isWorldOccluder(level, x, y, z)) continue;
                if (index == INVALID) {
                    index = ensureSection(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
                    floodSections[localSection] = index;
                }
                final long section = arenaPtr + (long) index * SECTION_SIZE_BYTES;
                final long ptr = section + LIGHT_START_BYTES + voxel;
                final byte previous = MemoryUtil.memGetByte(ptr);
                MemoryUtil.memPutByte(ptr, (byte) ((previous & 0xf0) | light));
                // A solid cell takes light in but passes none on, except an emitter's own: a glowstone is solid,
                // and refusing it too left every glowstone ship dark to the world.
                if (light == 1 || ((MemoryUtil.memGetInt(section + (long) (voxel >>> 5) * 4)
                    & (1 << (voxel & 31))) != 0 && !homeSeedCells.get(cell))) continue;
                // The bounds include each source's full range. These neighbors remain inside them.
                queueLight(cell + 1, light - 1);
                queueLight(cell - 1, light - 1);
                queueLight(cell + layer, light - 1);
                queueLight(cell - layer, light - 1);
                queueLight(cell + row, light - 1);
                queueLight(cell - row, light - 1);
            }
        }
        Arrays.fill(worldSections, 0, sections, null);
        return true;
    }

    private void queueLight(final int cell, final int light) {
        if (queuedLight[cell] >= light) return;
        queuedLight[cell] = (byte) light;
        lightQueues[light].add(cell);
    }

    private LevelChunkSection worldSection(final ClientLevel level, final int x, final int y, final int z) {
        if (level.isOutsideBuildHeight(y)) return null;
        final ChunkAccess chunk = level.getChunk(x >> 4, z >> 4,
            net.minecraft.world.level.chunk.ChunkStatus.FULL, false);
        if (chunk == null) return null;
        final LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
        return section.hasOnlyAir() ? null : section;
    }

    public int getBlockLightAt(BlockPos pos) {
        long sectionPos = SectionPos.asLong(pos);
        int idx = section2Index.get(sectionPos);
        if(idx == INVALID) return 0;
        int ix = (pos.getX() & 0xF) + 1;
        int iy = (pos.getY() & 0xF) + 1;
        int iz = (pos.getZ() & 0xF) + 1;
        int voxelIdx = ix + iz * 18 + iy * 18 * 18;
        long secPtr = arenaPtr + (long) idx * SECTION_SIZE_BYTES;
        long lightBytePtr = secPtr + LIGHT_START_BYTES + voxelIdx;
        return MemoryUtil.memGetByte(lightBytePtr) & 0xF;
    }

    /**
     * Trilinear-splat one ship voxel's occluder strength across the (up to)
     * 8 world cells it overlaps. The voxel center is at world
     * {@code (cwx, cwy, cwz)} (float) and occupies {@code [c-0.5, c+0.5]^3};
     * weight per cell is the volume of overlap. As the ship moves or
     * rotates sub-block, the weights redistribute smoothly across cells
     * instead of jumping at integer crossings, so the AO shadow tracks
     * ship motion continuously.
     *
     * <p>For an integer-positioned voxel (center at .5, .5, .5) the trilinear
     * weights collapse to 1.0 in the single containing cell and 0 elsewhere
     * — i.e., the integer case is identical to binary splat, so the FSH's
     * dynamic-triangle-split AO logic still recognizes "lone occluder"
     * patterns and produces clean triangular shapes. Sub-block positions
     * naturally produce multi-cell strengths, which fall through to the
     * default smooth-gradient interpolation — exactly what we want for
     * smooth rotation.
     */
    private void splatOccluderStrength(double cwx, double cwy, double cwz, ShipImage image) {
        // Voxel range [c-0.5, c+0.5] overlaps cells floor(c-0.5) and the next
        // one. wxLo is the cell with floor; wxHi is the cell above it.
        double bxF = cwx - 0.5;
        double byF = cwy - 0.5;
        double bzF = cwz - 0.5;
        int bx = (int) Math.floor(bxF);
        int by = (int) Math.floor(byF);
        int bz = (int) Math.floor(bzF);
        double fxHi = bxF - bx;
        double fyHi = byF - by;
        double fzHi = bzF - bz;
        double fxLo = 1.0 - fxHi;
        double fyLo = 1.0 - fyHi;
        double fzLo = 1.0 - fzHi;

        for (int cell = 0; cell < 8; cell++) {
            final int ox = cell & 1, oy = (cell >> 1) & 1, oz = cell >> 2;
            final double sizeX = ox == 0 ? fxLo : fxHi, sizeY = oy == 0 ? fyLo : fyHi, sizeZ = oz == 0 ? fzLo : fzHi;
            double weight = sizeX * sizeY * sizeZ;
            // The cuts take their share of the voxel's overlap with this cell, which sits against the cells' shared faces.
            if (weight > 0.0 && image.isCut()) {
                weight *= image.keptShare(bx + 1 + (ox - 0.5) * sizeX, by + 1 + (oy - 0.5) * sizeY,
                    bz + 1 + (oz - 0.5) * sizeZ, sizeX, sizeY, sizeZ);
            }
            writeOccluderAt(bx + ox, by + oy, bz + oz, weight);
        }
    }

    /**
     * Queue BFS seeds for an emitter voxel at world {@code (cwx, cwy, cwz)}
     * with light value {@code L}. Each of the (up to) 8 cells the voxel
     * overlaps gets a full-L seed when its trilinear weight is above a small
     * threshold — the BFS later max-merges between sources, so extra seeds
     * don't add brightness, they just keep the lit area tracking ship motion
     * smoothly across cell boundaries.
     */
    private void splatEmitterSeeds(double cwx, double cwy, double cwz, int lightValue) {
        if (lightValue <= 0) return;
        // The cell markShipVoxels gives the emitter's solid bit, with the same bias.
        homeX = (int) Math.floor(cwx + 1.0e-4);
        homeY = (int) Math.floor(cwy + 1.0e-4);
        homeZ = (int) Math.floor(cwz + 1.0e-4);
        double bxF = cwx - 0.5;
        double byF = cwy - 0.5;
        double bzF = cwz - 0.5;
        int bx = (int) Math.floor(bxF);
        int by = (int) Math.floor(byF);
        int bz = (int) Math.floor(bzF);
        double fxHi = bxF - bx;
        double fyHi = byF - by;
        double fzHi = bzF - bz;
        double fxLo = 1.0 - fxHi;
        double fyLo = 1.0 - fyHi;
        double fzLo = 1.0 - fzHi;

        // 0.01 threshold so cells barely overlapping the voxel don't waste a
        // whole BFS expansion. The discrete on/off at the threshold is small
        // enough to be invisible — the dominant cells (weight > 0.5) carry
        // the bulk of the light pattern.
        final double T = 0.01;
        if (fxLo * fyLo * fzLo > T) seedEmitter(bx,     by,     bz,     lightValue);
        if (fxHi * fyLo * fzLo > T) seedEmitter(bx + 1, by,     bz,     lightValue);
        if (fxLo * fyHi * fzLo > T) seedEmitter(bx,     by + 1, bz,     lightValue);
        if (fxHi * fyHi * fzLo > T) seedEmitter(bx + 1, by + 1, bz,     lightValue);
        if (fxLo * fyLo * fzHi > T) seedEmitter(bx,     by,     bz + 1, lightValue);
        if (fxHi * fyLo * fzHi > T) seedEmitter(bx + 1, by,     bz + 1, lightValue);
        if (fxLo * fyHi * fzHi > T) seedEmitter(bx,     by + 1, bz + 1, lightValue);
        if (fxHi * fyHi * fzHi > T) seedEmitter(bx + 1, by + 1, bz + 1, lightValue);
    }

    private int homeX, homeY, homeZ;

    private void seedEmitter(int wx, int wy, int wz, int lightValue) {
        pendingEmitterX.add(wx);
        pendingEmitterY.add(wy);
        pendingEmitterZ.add(wz);
        pendingEmitterL.add(lightValue);
        pendingEmitterHome.add(wx == homeX && wy == homeY && wz == homeZ);
    }

    private void writeOccluderAt(int wx, int wy, int wz, double weight) {
        if (weight <= 0.0) return;
        int strength = (int) Math.round(Math.min(1.0, weight) * 15.0);
        if (strength <= 0) return;
        int idx = ensureSection(SectionPos.asLong(wx >> 4, wy >> 4, wz >> 4));
        int ix = (wx & 15) + 1;
        int iy = (wy & 15) + 1;
        int iz = (wz & 15) + 1;
        int voxelIdx = ix + iz * 18 + iy * 18 * 18;
        long lightBytePtr = arenaPtr + (long) idx * SECTION_SIZE_BYTES + LIGHT_START_BYTES + voxelIdx;
        byte existing = MemoryUtil.memGetByte(lightBytePtr);
        int curOccl = (existing >> 4) & 0xF;
        int curBlock = existing & 0xF;
        int newOccl = Math.max(curOccl, strength);
        MemoryUtil.memPutByte(lightBytePtr, (byte) ((newOccl << 4) | curBlock));
    }

    /**
     * Vanilla-style block-light flood from {@code (wx, wy, wz)} carrying
     * {@code lightValue}, decrementing 1 per step. Skips cells whose solid bit
     * is set in the storage (ship walls block their own light) and cells that
     * already hold a brighter value (saves redundant work and gives correct
     * max-merge behavior on overlapping emitters). Capped at
     * {@link #MAX_LIGHT_DILATION} so a glowstone-rich ship can't blow the
     * per-frame budget.
     */
    private void bfsLight(LevelAccessor level, int sx, int sy, int sz, int startLight, boolean home) {
        if (startLight <= 0) return;
        // Start the BFS at the emitter's full value (so a torch shines as
        // brightly as a torch does). MAX_LIGHT_DILATION (= vanilla's 15) is
        // already the natural ceiling because light decrements to 0 in <=15
        // steps — keeping `startLight` here without the min() removes the
        // accidental brightness clamp that made every emitter look dim.
        int start = Math.min(startLight, MAX_LIGHT_DILATION);
        bfsX.clear(); bfsY.clear(); bfsZ.clear(); bfsL.clear();
        bfsX.add(sx); bfsY.add(sy); bfsZ.add(sz); bfsL.add(start);
        int head = 0;
        while (head < bfsX.size()) {
            int x = bfsX.getInt(head);
            int y = bfsY.getInt(head);
            int z = bfsZ.getInt(head);
            int l = bfsL.getInt(head);
            head++;

            long sectionPos = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
            int ix = (x & 15) + 1;
            int iy = (y & 15) + 1;
            int iz = (z & 15) + 1;
            int voxelIdx = ix + iz * 18 + iy * 18 * 18;
            int idx = section2Index.get(sectionPos);
            // Old frame data must not stop the current light update.
            if (idx != INVALID && requestedThisFrame.contains(sectionPos)) {
                long lightPtr = arenaPtr + (long) idx * SECTION_SIZE_BYTES + LIGHT_START_BYTES + voxelIdx;
                if ((MemoryUtil.memGetByte(lightPtr) & 0xF) >= l) continue;
            }

            // Check the world only when this cell can receive more light.
            if (isWorldOccluder(level, x, y, z)) continue;

            idx = ensureSection(sectionPos);
            long secPtr = arenaPtr + (long) idx * SECTION_SIZE_BYTES;

            // Solid voxels (ship walls) block light propagation. We let the
            // emitter cell itself ignore the solid check: the emitter's host
            // block can be a torch (non-solid) or a glowstone (solid) — for
            // the host cell we still write, but we don't propagate further if
            // it's solid.
            long solidWordPtr = secPtr + SOLID_START_BYTES + (long)(voxelIdx >>> 5) * 4L;
            int solidWord = MemoryUtil.memGetInt(solidWordPtr);
            boolean isSolid = (solidWord & (1 << (voxelIdx & 31))) != 0;

            long lightBytePtr = secPtr + LIGHT_START_BYTES + voxelIdx;
            byte existing = MemoryUtil.memGetByte(lightBytePtr);
            int curLight = existing & 0xF;
            if (curLight >= l) continue;
            MemoryUtil.memPutByte(lightBytePtr, (byte) ((existing & 0xF0) | (l & 0xF)));

            // No propagation through solid, except out of the emitter's own cell (a glowstone is solid).
            if (isSolid && !(home && x == sx && y == sy && z == sz)) continue;

            int nl = l - 1;
            if (nl <= 0) continue;
            bfsX.add(x + 1); bfsY.add(y); bfsZ.add(z); bfsL.add(nl);
            bfsX.add(x - 1); bfsY.add(y); bfsZ.add(z); bfsL.add(nl);
            bfsX.add(x); bfsY.add(y + 1); bfsZ.add(z); bfsL.add(nl);
            bfsX.add(x); bfsY.add(y - 1); bfsZ.add(z); bfsL.add(nl);
            bfsX.add(x); bfsY.add(y); bfsZ.add(z + 1); bfsL.add(nl);
            bfsX.add(x); bfsY.add(y); bfsZ.add(z - 1); bfsL.add(nl);
        }
    }

    private boolean isWorldOccluder(final LevelAccessor level, final int x, final int y, final int z) {
        scratchBlockPos.set(x, y, z);
        return level.getBlockState(scratchBlockPos).canOcclude();
    }

    /** Allocate or reuse a section for {@code sectionPos}, zeroing it on first
     *  request this frame. */
    private int ensureSection(long sectionPos) {
        if (lastSectionIndex != INVALID && lastSectionPos == sectionPos) return lastSectionIndex;
        lastSectionPos = sectionPos;
        lastSectionIndex = INVALID;
        if (requestedThisFrame.add(sectionPos)) {
            int existing = section2Index.get(sectionPos);
            if (existing == INVALID) {
                int idx = allocate();
                section2Index.put(sectionPos, idx);
                lut.add(sectionPos, idx);
                lutDirty = true;
                if (!gpuMode) {
                    MemoryUtil.memSet(arenaPtr + (long) idx * SECTION_SIZE_BYTES, 0, SECTION_SIZE_BYTES);
                    changed.set(idx);
                }
                lastSectionIndex = idx;
                return idx;
            } else {
                if (!gpuMode) {
                    // Re-using a section from last frame: zero it before writing.
                    MemoryUtil.memSet(arenaPtr + (long) existing * SECTION_SIZE_BYTES, 0,
                        SECTION_SIZE_BYTES);
                    changed.set(existing);
                }
                lastSectionIndex = existing;
                return existing;
            }
        }
        lastSectionIndex = section2Index.get(sectionPos);
        return lastSectionIndex;
    }

    /** Whether the GPU flood wrote the sections (light bytes in 16ths of a level) or the CPU BFS did (a nibble). */
    public boolean isGpuMode() {
        return gpuMode;
    }

    public void setGpuMode(final boolean gpuMode) {
        this.gpuMode = gpuMode;
    }

    public int sectionsBufferId() {
        ensureGlObjects();
        return sectionsBuffer;
    }

    public int lutBufferId() {
        ensureGlObjects();
        return lutBuffer;
    }

    /** Number of arena slots, allocated or free. */
    public int capacity() {
        return capacity;
    }

    /**
     * Slots the GPU-path buffers hold: the highest slot in use plus headroom, rather than the arena's
     * capacity. Slots are handed out lowest first, so this follows how many sections are live at once,
     * while the capacity doubles past it. The flood's working buffers, at about 49 KB a slot, are sized
     * against this too; sizing them by capacity reallocated over 100 MB of VRAM in the frame a scattering
     * tower of ships pushed the capacity from 1024 to 2048. Set by {@link #uploadForGpu}; it only grows.
     */
    public int gpuSlots() {
        return gpuSlots;
    }

    private int gpuSlots = 0;

    /**
     * Raise {@link #gpuSlots} to cover the highest slot now in use, with half again as headroom. No GL; the
     * offline harness in autotest/perf/harness runs it to measure the reallocations.
     */
    public void updateGpuSlots() {
        final int span = free.previousClearBit(capacity - 1) + 1;
        if (span > gpuSlots || gpuSlots == 0) {
            gpuSlots = Math.min(capacity, Math.max(DEFAULT_CAPACITY, span + span / 2));
        }
    }

    /**
     * Allocate (without writing) every section intersecting the given world-space AABB, so the
     * compute passes have somewhere to stamp into and a LUT entry to find it by. Mirrors
     * {@link VsShipLightStorage#requestSectionsInAabb}; the 1-block pad keeps the tracked set from
     * flipping frame to frame on sub-block jitter, which would otherwise force a LUT rebuild.
     */
    public void ensureSectionsInAabb(final LevelAccessor level,
        double minX, double minY, double minZ,
        double maxX, double maxY, double maxZ) {
        minX -= 1.0; minY -= 1.0; minZ -= 1.0;
        maxX += 1.0; maxY += 1.0; maxZ += 1.0;

        final int sxMin = SectionPos.blockToSectionCoord((int) Math.floor(minX));
        final int syMin = SectionPos.blockToSectionCoord((int) Math.floor(minY));
        final int szMin = SectionPos.blockToSectionCoord((int) Math.floor(minZ));
        final int sxMax = SectionPos.blockToSectionCoord((int) Math.floor(maxX));
        final int syMax = SectionPos.blockToSectionCoord((int) Math.floor(maxY));
        final int szMax = SectionPos.blockToSectionCoord((int) Math.floor(maxZ));

        final long count = (long) (sxMax - sxMin + 1) * (syMax - syMin + 1) * (szMax - szMin + 1);
        if (count > MAX_SECTIONS_PER_REQUEST) {
            return;
        }
        for (int sy = syMin; sy <= syMax; sy++) {
            for (int sz = szMin; sz <= szMax; sz++) {
                for (int sx = sxMin; sx <= sxMax; sx++) {
                    ensureSection(SectionPos.asLong(sx, sy, sz));
                }
            }
        }
    }

    private static final int MAX_SECTIONS_PER_REQUEST = 4096;

    /** {@link #ensureSectionsInAabb} for bounds already in sections: six ints from {@code at} on, minimum then maximum. */
    public void ensureSections(final IntArrayList bounds, final int at) {
        for (int sy = bounds.getInt(at + 1); sy <= bounds.getInt(at + 4); sy++) {
            for (int sz = bounds.getInt(at + 2); sz <= bounds.getInt(at + 5); sz++) {
                for (int sx = bounds.getInt(at); sx <= bounds.getInt(at + 3); sx++) ensureSection(SectionPos.asLong(sx, sy, sz));
            }
        }
    }

    /** Whether a section was asked for this frame, rather than kept for a while from before. */
    public boolean isRequested(final int x, final int y, final int z) {
        return requestedThisFrame.contains(SectionPos.asLong(x, y, z));
    }

    public void addRequested(final it.unimi.dsi.fastutil.longs.LongSet to) {
        to.addAll(requestedThisFrame);
    }

    /** Sections asked for so far this frame. */
    public int requestedSections() {
        return requestedThisFrame.size();
    }

    /**
     * Write one {@code ivec4(arenaSlot, sectionX, sectionY, sectionZ)} per live section into
     * {@code out}, returning how many were written. The compute dispatches are sized against this
     * count, so free arena slots cost nothing.
     */
    public int fillActiveSlotPositions(final IntArrayList out) {
        out.clear();
        final ObjectIterator<Long2IntMap.Entry> it = section2Index.long2IntEntrySet().iterator();
        int written = 0;
        while (it.hasNext()) {
            final Long2IntMap.Entry entry = it.next();
            final long sectionPos = entry.getLongKey();
            out.add(entry.getIntValue());
            out.add(SectionPos.x(sectionPos));
            out.add(SectionPos.y(sectionPos));
            out.add(SectionPos.z(sectionPos));
            written++;
        }
        return written;
    }

    /**
     * GPU-path upload: size the section buffer to {@link #gpuSlots} and refresh the LUT. The
     * section contents themselves come from the pack compute pass, so nothing is copied up from the
     * CPU arena.
     */
    public void uploadForGpu() {
        uploadForGpu(0);
    }

    private int gpuTailCapacity, gpuGeneration;

    /** The int in the section buffer that the room behind the sections starts at; see {@link #uploadForGpu(int)}. */
    public int gpuTail() {
        return gpuSlots * SECTION_SIZE_INTS;
    }

    /** Changes whenever the section buffer lost its contents. */
    public int gpuGeneration() {
        return gpuGeneration;
    }

    /** {@link #uploadForGpu()} with room for {@code tailInts} more ints behind the sections. */
    public void uploadForGpu(final int tailInts) {
        ensureGlObjects();
        updateGpuSlots();
        if (tailInts > gpuTailCapacity) gpuTailCapacity = tailInts + tailInts / 2;
        final int needed = gpuSlots * SECTION_SIZE_BYTES + gpuTailCapacity * 4;
        if (currentSectionsByteSize != needed) {
            gpuGeneration++;
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, sectionsBuffer);
            GL15.nglBufferData(GL31.GL_TEXTURE_BUFFER, needed, MemoryUtil.NULL, GL15.GL_DYNAMIC_DRAW);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            currentSectionsByteSize = needed;
            // glBufferData orphans the data store; some drivers cache the store reference at
            // glTexBuffer time and won't see the new one otherwise.
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, sectionsTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL_R32UI(), sectionsBuffer);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
        changed.clear();
        uploadLut();
    }

    /**
     * Drop every tracked section and publish the now-empty LUT. Used when the GPU path has to skip a
     * frame: leaving the LUT pointing at sections the pack pass never refreshed would have shaders
     * sample stale light, whereas an empty LUT reads as "no data here" and they fall back cleanly.
     */
    public void clearAll() {
        if (!section2Index.isEmpty()) {
            final ObjectIterator<Long2IntMap.Entry> it = section2Index.long2IntEntrySet().iterator();
            while (it.hasNext()) {
                final Long2IntMap.Entry entry = it.next();
                free.set(entry.getIntValue());
                changed.clear(entry.getIntValue());
                lut.remove(entry.getLongKey());
                it.remove();
            }
            lutDirty = true;
        }
        requestedThisFrame.clear();
        ensureGlObjects();
        uploadLut();
    }

    /** Release any sections that no ship populated this frame. */
    /**
     * How many frames a section survives after it stops being requested.
     *
     * <p>Hysteresis, not caching. The tracked region is the ships' reach rounded out to whole 16-block
     * sections, so a ship drifting across a section boundary makes the section span flip back and
     * forth: measured at 27 sections one frame, 36 the next, and back again five frames later. Because
     * the fragment shaders treat "no section here" as UNLIT, each flip switched light on and off across
     * a whole 16-block region -- popping far larger than anything sub-block quantisation causes.
     *
     * <p>Letting a dropped section linger means the set only ever grows during a crossing and settles
     * afterwards, so the boundary is crossed once instead of oscillated over. The cost is a handful of
     * stale sections held for a fraction of a second.
     */
    private static final int SECTION_LINGER_FRAMES = 30;

    /** Whether any section is only here for {@link #SECTION_LINGER_FRAMES}: the next {@link #pruneUnused} calls let it go. */
    public boolean hasLingeringSections() {
        return !unusedFrames.isEmpty();
    }

    public void pruneUnused() {
        lastSectionIndex = INVALID;
        if (section2Index.isEmpty()) return;
        ObjectIterator<Long2IntMap.Entry> it = section2Index.long2IntEntrySet().iterator();
        boolean anyRemoved = false;
        while (it.hasNext()) {
            Long2IntMap.Entry entry = it.next();
            long sec = entry.getLongKey();
            if (requestedThisFrame.contains(sec)) {
                unusedFrames.remove(sec);
                continue;
            }
            final int idle = unusedFrames.getOrDefault(sec, 0) + 1;
            if (idle < SECTION_LINGER_FRAMES) {
                unusedFrames.put(sec, idle);
                continue;
            }
            unusedFrames.remove(sec);
            int idx = entry.getIntValue();
            free.set(idx);
            changed.clear(idx);
            lut.remove(sec);
            it.remove();
            anyRemoved = true;
        }
        if (anyRemoved) lutDirty = true;
    }

    /** Frames each tracked section has gone unrequested; see {@link #SECTION_LINGER_FRAMES}. */
    private final Long2IntMap unusedFrames = new Long2IntOpenHashMap();

    public void upload() {
        ensureGlObjects();
        if (!changed.isEmpty()) {
            int needed = capacity * SECTION_SIZE_BYTES;
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, sectionsBuffer);
            boolean orphaned = currentSectionsByteSize != needed;
            if (orphaned) {
                GL15.nglBufferData(GL31.GL_TEXTURE_BUFFER, needed, arenaPtr, GL15.GL_DYNAMIC_DRAW);
                currentSectionsByteSize = needed;
            } else {
                for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
                    GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER,
                            (long) i * SECTION_SIZE_BYTES,
                            SECTION_SIZE_BYTES,
                            arenaPtr + (long) i * SECTION_SIZE_BYTES);
                }
            }
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            if (orphaned) {
                GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, sectionsTexture);
                GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL_R32UI(), sectionsBuffer);
                GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            }
            changed.clear();
        }
        uploadLut();
    }

    private void uploadLut() {
        if (!lutDirty) {
            return;
        }
        lut.flattenInto(lutScratch);
        int sizeInts = lutScratch.size();
        int neededBytes = Math.max(4, sizeInts * 4);
        if (lutUploadBuf == null || lutUploadBuf.capacity() < neededBytes) {
            int newCap = Math.max(neededBytes, lutUploadBuf == null ? 1024 : lutUploadBuf.capacity() * 2);
            lutUploadBuf = ByteBuffer.allocateDirect(newCap).order(ByteOrder.nativeOrder());
        }
        IntBuffer ib = lutUploadBuf.asIntBuffer();
        if (sizeInts > 0) ib.put(lutScratch.elements(), 0, sizeInts);
        ib.flip();
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, lutBuffer);
        GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, ib, GL15.GL_DYNAMIC_DRAW);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, lutTexture);
        GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL_R32UI(), lutBuffer);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        lutDirty = false;
    }

    public void bind(int sectionsTextureUnit, int lutTextureUnit) {
        ensureGlObjects();
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + sectionsTextureUnit);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, sectionsTexture);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + lutTextureUnit);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, lutTexture);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
    }

    public boolean hasAnySections() {
        return !section2Index.isEmpty();
    }

    public int trackedSectionCount() {
        return section2Index.size();
    }

    public Set<Long> trackedSections() { return Set.copyOf(section2Index.keySet()); }

    /** The arena index of a tracked section, or -1: for reading the GPU sections back in diagnostics. */
    public int lookupSection(final int sx, final int sy, final int sz) {
        final int index = section2Index.get(SectionPos.asLong(sx, sy, sz));
        return index == INVALID ? -1 : index;
    }

    private void ensureGlObjects() {
        if (sectionsBuffer == 0) {
            sectionsBuffer = GL15.glGenBuffers();
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, sectionsBuffer);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        }
        if (sectionsTexture == 0) {
            sectionsTexture = GL11.glGenTextures();
            // glGenBuffers only reserves a name; the buffer object itself does not exist until the
            // name is first bound, and glTexBuffer against a name that is not yet a buffer object
            // raises GL_INVALID_OPERATION. Bind once here so the association below is valid.
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, sectionsBuffer);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, sectionsTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL_R32UI(), sectionsBuffer);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
        if (lutBuffer == 0) {
            lutBuffer = GL15.glGenBuffers();
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, lutBuffer);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        }
        if (lutTexture == 0) {
            lutTexture = GL11.glGenTextures();
            // glGenBuffers only reserves a name; the buffer object itself does not exist until the
            // name is first bound, and glTexBuffer against a name that is not yet a buffer object
            // raises GL_INVALID_OPERATION. Bind once here so the association below is valid.
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, lutBuffer);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, lutTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL_R32UI(), lutBuffer);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
    }

    private static int GL_R32UI() {
        return 0x8236;
    }

    private int allocate() {
        int idx = free.nextSetBit(0);
        if (idx < 0) {
            grow();
            idx = free.nextSetBit(0);
        }
        free.clear(idx);
        return idx;
    }

    private void grow() {
        int newCapacity = capacity * 2;
        final long newPtr;
        if (gpuMode) {
            // The compute passes fill the sections on the GPU and nothing reads this arena, so skip
            // copying it (tens of MB at a thousand sections). Zeroed reads as unlit should the CPU path
            // take over before every section is rewritten.
            newPtr = MemoryUtil.nmemCalloc(newCapacity, SECTION_SIZE_BYTES);
        } else {
            newPtr = MemoryUtil.nmemAlloc((long) newCapacity * SECTION_SIZE_BYTES);
            MemoryUtil.memCopy(arenaPtr, newPtr, (long) capacity * SECTION_SIZE_BYTES);
        }
        MemoryUtil.nmemFree(arenaPtr);
        arenaPtr = newPtr;
        for (int i = capacity; i < newCapacity; i++) free.set(i);
        capacity = newCapacity;
        currentSectionsByteSize = -1;
        for (int i = 0; i < capacity; i++) {
            if (!free.get(i)) changed.set(i);
        }
    }
}
