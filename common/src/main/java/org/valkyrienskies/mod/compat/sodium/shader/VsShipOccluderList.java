package org.valkyrienskies.mod.compat.sodium.shader;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import java.util.Arrays;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

import com.mojang.blaze3d.platform.GlStateManager;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;

import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.primitives.AABBic;

import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;

/**
 * Per-frame list of every ship voxel that casts AO ({@link VsShipVoxelCache#castsAo}), packed into a buffer texture.
 * Mirrors {@link VsShipEmitterList} structurally but populates from AO
 * occluders instead of light-emitting voxels.
 *
 * <p>Used by the chunk vertex shaders for ship-to-world and ship-to-ship AO.
 * Iterating voxel centers directly (rather than reading from the
 * world-grid-aligned cell strengths in {@link VsWorldFromShipLightStorage})
 * lets the AO shadow follow the ship's transform continuously — including
 * rotation — because the world coords are continuous floats, not
 * grid-quantized.
 *
 * <p>Layout, two RGBA32F texels per entry. Each ship's voxels arrive as one
 * contiguous run, and a directory of the runs follows the last voxel
 * ({@code n = size()}):
 * <pre>
 *   texel 2i:        vec4(worldX, worldY, worldZ, ship index)   voxel i
 *   texel 2i+1:      vec4(qx, qy, qz, qw)   ship-to-world rotation
 *   texel 2n:        vec4(world AABB min of all voxels, number of runs)
 *   texel 2n+1:      vec4(world AABB max of all voxels, first texel of the LOD block)
 *   texel 2n+2+2r:   vec4(run r's AABB min, first voxel)
 *   texel 2n+3+2r:   vec4(run r's AABB max, end voxel + 65536 * slot)
 *   texel g = 2n+2+2R (R runs):
 *                    vec4(grid min corner, 1 / cell size)
 *   texel g+1:       vec4(grid cells along x, y, z, offset of the run lists from texel g)
 *   texel g+2+c:     vec4(first list entry, entry count, 0, 0)   cell c = x + X * (y + Y * z)
 *   list entry k:    texels g + list offset + 2k and 2k+1: a copy of that run's two directory texels
 *   then the LOD block, {@link VsShipAoLod#TEXELS} texels: the distance tiers (see {@link VsShipAoLod})
 * </pre>
 * The grid serves the fragment shader's crowd fallback, which otherwise tested every run at every fragment
 * of a crowded triangle. Each cell lists, in ascending order, a copy of the directory entry of every run whose AABB
 * comes within {@link #AO_SHADE_REACH} of the cell. A fragment tests just its own cell's runs, in the order a scan of
 * all of them would reach them, and every run left out would fail its reach test anyway, so the result is the
 * same.
 * A vertex keeps at most one run per slot and hands each to the fragment
 * shader as its own set of varyings. Runs that come within
 * {@link #AO_SLOT_SEPARATION} of each other get different slots, so the
 * vertices of a triangle always pick the same run for every slot that can
 * shade it. A crowd too big for the slots is handled per fragment from the
 * same buffer.
 */
public class VsShipOccluderList {
    /** Cap on occluders tracked per frame. The shader's loop is bounded
     *  too; keep these in sync. 1024 entries × 32 bytes = 32 KB GPU buffer
     *  (each voxel uses 2 RGBA32F texels: vec4 position + vec4 quaternion). */
    public static final int MAX_OCCLUDERS = 1024;
    /** Ship-AO slots per vertex. Matches VSAO_SLOTS in the chunk vertex shaders. */
    public static final int AO_SLOTS = 3;
    /** Twice the chunk vertex shaders' VSAO_REACH, so no vertex is ever in
     *  reach of two runs that share a slot. */
    private static final float AO_SLOT_SEPARATION = 2.0f * 4.5f;
    /** 8 floats per voxel: position vec4 (worldX, worldY, worldZ, payload)
     *  followed by ship-frame rotation quaternion (qx, qy, qz, qw). The
     *  shader fetches both texels per voxel and rotates the
     *  fragment-to-voxel offset into ship frame so the Manhattan SDF
     *  axes line up with the ship's axes — that way the AO octagon
     *  visibly rotates with the ship instead of staying world-aligned. */
    private static final int BYTES_PER_OCCLUDER = 32;
    /** The fragment shaders' VSAO_SHADE_REACH: no voxel shades a point farther away than this. */
    private static final float AO_SHADE_REACH = 2.7f;
    /** Grid cells at most; a crowd that would need more gets coarser cells. */
    private static final int MAX_GRID_CELLS = 16384;
    /** Run-list entries at most, summed over all cells; two texels each. */
    private static final int MAX_GRID_ENTRIES = 65536;
    /** Slack on every grid bound, so float rounding can only ever list a run in a list too many. */
    private static final float GRID_MARGIN = 0.01f;
    private static final int BYTES_PER_TEXEL = 16;

    private final long arenaPtr;
    private int count = 0;

    // The run directory: one run per ship, since each ship's voxels are appended contiguously.
    private int runCount = 0;
    private final int[] runShip = new int[MAX_OCCLUDERS];
    private final int[] runStart = new int[MAX_OCCLUDERS];
    private final int[] runEnd = new int[MAX_OCCLUDERS];
    private final int[] runSlot = new int[MAX_OCCLUDERS];
    private final float[] runMin = new float[MAX_OCCLUDERS * 3];
    private final float[] runMax = new float[MAX_OCCLUDERS * 3];
    private final float[] slotNearest = new float[AO_SLOTS];
    private final int[] cellCounts = new int[MAX_GRID_CELLS];
    private final int[] cellFirst = new int[MAX_GRID_CELLS];
    private final float[] gridLo = new float[3];
    /** visitCells' per-axis squared gaps from the run to each cell of its range (cells along an axis <= MAX_GRID_CELLS). */
    private final float[] gapX = new float[MAX_GRID_CELLS];
    private final float[] gapY = new float[MAX_GRID_CELLS];
    private final float[] gapZ = new float[MAX_GRID_CELLS];
    /** writeGrid's (run, cell) pairs, in run order: pairCell[k] is a cell, run r's pairs are pairStart[r] .. pairStart[r + 1]. */
    private final int[] pairCell = new int[MAX_GRID_ENTRIES];
    private final int[] pairStart = new int[MAX_OCCLUDERS + 1];
    /** writeGrid's next free list entry per cell while it fills the lists. */
    private final int[] cellNext = new int[MAX_GRID_CELLS];
    private final int[] gridDims = new int[3];
    /** Texels the directory, grid and LOD block take after the voxels, set by writeDirectory. */
    private int directoryTexels = 0;
    /** First texel of the LOD block, set by writeDirectory. */
    private int lodTexel = 0;
    private final VsShipAoLod lod = new VsShipAoLod();

    private int buffer = 0;
    private int texture = 0;
    private int currentByteSize = 0;
    /**
     * The voxels the buffer holds, as last uploaded: occluders are in world space, so while no ship moves or changes
     * every frame appends the same bytes, and {@link #upload} can keep the directory, grid and buffer it has.
     */
    private final long uploadedPtr = MemoryUtil.nmemAlloc((long) MAX_OCCLUDERS * BYTES_PER_OCCLUDER);
    private int uploadedCount = 0;

    private final Vector3d scratch = new Vector3d();
    /**
     * Per-frame ship id -> small dense index, stored in each voxel's spare {@code .w} slot so the ship
     * shader can tell a voxel's owner from the ship it is currently drawing. A ship's own AO is already
     * baked into its mesh by the chunk mesher, so re-applying it per fragment would double-darken it;
     * the shader skips voxels whose index matches the ship being drawn.
     */
    private final Long2IntMap shipIndices = new Long2IntOpenHashMap();
    /** The next index to give out. A ship in several pieces takes one for each, so its pieces shade one another. */
    private int nextIndex;
    /** {@link #facesShaded} of each ship, for the voxels last uploaded. */
    private final Long2IntOpenHashMap facesByShip = new Long2IntOpenHashMap();
    private final Quaterniond scratchQuat = new Quaterniond();
    private final BlockPos.MutableBlockPos scratchBlockPos = new BlockPos.MutableBlockPos();

    public VsShipOccluderList() {
        // Voxels, then the directory: one header entry plus at most one run per voxel; then the grid and the LOD block.
        arenaPtr = MemoryUtil.nmemAlloc((2L * MAX_OCCLUDERS + 1) * BYTES_PER_OCCLUDER
            + (2L + MAX_GRID_CELLS + 2L * MAX_GRID_ENTRIES + VsShipAoLod.TEXELS) * BYTES_PER_TEXEL);
    }

    public void delete() {
        if (arenaPtr != 0L) MemoryUtil.nmemFree(arenaPtr);
        if (uploadedPtr != 0L) MemoryUtil.nmemFree(uploadedPtr);
        uploadedCount = 0;
        if (buffer != 0) { GL15.glDeleteBuffers(buffer); buffer = 0; }
        if (texture != 0) { GL11.glDeleteTextures(texture); texture = 0; }
    }

    public void beginFrame() {
        count = 0;
        runCount = 0;
        nextIndex = 0;
        shipIndices.clear();
    }

    /** This ship's index if it contributed occluders this frame, else -1. Never assigns. A split ship's pieces follow on. */
    public int indexOfShip(final long shipId) {
        return shipIndices.getOrDefault(shipId, -1);
    }

    /**
     * The sides of a ship that another ship's voxels could shade, a bit per face slot (VsVertexFlagPacker: down, up, north,
     * south, west, east in the ship's own axes); 0 when no ship is near enough to matter.
     *
     * <p>A voxel shades a face only from in front of its plane. A side whose planes all have every near run behind them,
     * down to the plane of the ship's far edge, has nothing to shade it, and its vertices need not look: the outside of a
     * pile of ships is all such sides. Only full cubes' faces take ship AO, so the planes are whole blocks apart.
     */
    public int facesShaded(final ClientShip ship, final int shipIndex) {
        // The voxels are in world space, so while they are the same bytes no ship among them has moved, this one included.
        // Not so for a ship the list had no more room for.
        if (!hasRun(shipIndex)) return findFacesShaded(ship, shipIndex);
        final int known = facesByShip.getOrDefault(ship.getId(), -1);
        if (known >= 0) return known;
        final int faces = findFacesShaded(ship, shipIndex);
        facesByShip.put(ship.getId(), faces);
        return faces;
    }

    private boolean hasRun(final int shipIndex) {
        for (int r = 0; r < runCount; r++) {
            if (runShip[r] == shipIndex) return true;
        }
        return false;
    }

    private int findFacesShaded(final ClientShip ship, final int shipIndex) {
        final var box = ship.getRenderAABB();
        final AABBic blocks = ship.getShipAABB();
        if (box == null || blocks == null) return 63;
        final Matrix4dc m = ship.getRenderTransform().getShipToWorld();
        final double reach = 0.5 * AO_SLOT_SEPARATION;
        int faces = 0;
        for (int r = 0; r < runCount && faces != 63; r++) {
            if (runShip[r] == shipIndex) continue;
            final int k = r * 3;
            if (runMin[k] - reach > box.maxX() || runMax[k] + reach < box.minX()
                || runMin[k + 1] - reach > box.maxY() || runMax[k + 1] + reach < box.minY()
                || runMin[k + 2] - reach > box.maxZ() || runMax[k + 2] + reach < box.minZ()) continue;
            final double cx = 0.5 * (runMin[k] + runMax[k]), hx = 0.5 * (runMax[k] - runMin[k]);
            final double cy = 0.5 * (runMin[k + 1] + runMax[k + 1]), hy = 0.5 * (runMax[k + 1] - runMin[k + 1]);
            final double cz = 0.5 * (runMin[k + 2] + runMax[k + 2]), hz = 0.5 * (runMax[k + 2] - runMin[k + 2]);
            // The run's extent along each ship axis, in ship coordinates. The columns are the axes times the scale, so
            // dividing by the scale squared undoes both.
            for (int axis = 0; axis < 3; axis++) {
                final double ax = m.get(axis, 0), ay = m.get(axis, 1), az = m.get(axis, 2);
                final double inverse = 1.0 / (ax * ax + ay * ay + az * az);
                final double middle = ((cx - m.m30()) * ax + (cy - m.m31()) * ay + (cz - m.m32()) * az) * inverse;
                final double half = (hx * Math.abs(ax) + hy * Math.abs(ay) + hz * Math.abs(az)) * inverse;
                final int min = axis == 0 ? blocks.minX() : axis == 1 ? blocks.minY() : blocks.minZ();
                final int max = axis == 0 ? blocks.maxX() : axis == 1 ? blocks.maxY() : blocks.maxZ();
                // Face slots: y 0 and 1, z 2 and 3, x 4 and 5, the negative side first.
                final int slot = axis == 0 ? 4 : axis == 1 ? 0 : 2;
                if (middle - half < max - 1) faces |= 1 << slot;
                if (middle + half > min + 1) faces |= 2 << slot;
            }
        }
        return faces;
    }

    /** Dense per-frame index for a ship drawn whole, assigned on first use. */
    public int indexForShip(final long shipId) {
        return indexForShip(shipId, 1);
    }

    /** The first of {@code images} per-frame indices for a ship, one per place it shows up in, assigned on first use. */
    public int indexForShip(final long shipId, final int images) {
        final int existing = shipIndices.getOrDefault(shipId, -1);
        if (existing >= 0) {
            return existing;
        }
        final int assigned = nextIndex;
        nextIndex += images;
        shipIndices.put(shipId, assigned);
        return assigned;
    }

    /** Diagnostics: the occluder positions and owners this frame, "x,y,z#ship" each. */
    public String describe() {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            final long offset = arenaPtr + (long) i * BYTES_PER_OCCLUDER;
            out.append(String.format(java.util.Locale.ROOT, " %.2f,%.2f,%.2f#%d", MemoryUtil.memGetFloat(offset),
                MemoryUtil.memGetFloat(offset + 4), MemoryUtil.memGetFloat(offset + 8),
                (int) MemoryUtil.memGetFloat(offset + 12)));
        }
        return out.append(" ids=").append(shipIndices).toString();
    }

    public int size() {
        return count;
    }

    /** Whether {@link #appendOccluder} would drop any more voxels. */
    public boolean isFull() {
        return count >= MAX_OCCLUDERS;
    }

    /** Walk a ship's voxels, find solid blocks, transform centers to world. */
    public void populateFromShip(LevelAccessor level, ClientShip ship) {
        AABBic shipyardAabb = ship.getShipAABB();
        if (shipyardAabb == null) return;

        ShipTransform xform = ship.getRenderTransform();
        Matrix4dc shipToWorld = xform.getShipToWorld();
        // Pull the rotation out of the ship's transform once per ship —
        // every voxel of this ship shares the same quaternion. The shader
        // applies its inverse to the fragment-to-voxel offset to express
        // the SDF in the ship's local frame, so the Manhattan tent
        // (octagonal shadow) rotates with the ship.
        shipToWorld.getNormalizedRotation(scratchQuat);
        float qx = (float) scratchQuat.x;
        float qy = (float) scratchQuat.y;
        float qz = (float) scratchQuat.z;
        float qw = (float) scratchQuat.w;

        int xMin = shipyardAabb.minX();
        int yMin = shipyardAabb.minY();
        int zMin = shipyardAabb.minZ();
        int xMax = shipyardAabb.maxX();
        int yMax = shipyardAabb.maxY();
        int zMax = shipyardAabb.maxZ();

        for (int sy = yMin; sy <= yMax; sy++) {
            for (int sz = zMin; sz <= zMax; sz++) {
                for (int sx = xMin; sx <= xMax; sx++) {
                    if (count >= MAX_OCCLUDERS) return;
                    scratchBlockPos.set(sx, sy, sz);
                    BlockState state = level.getBlockState(scratchBlockPos);
                    if (state.isAir()) continue;
                    if (!VsShipVoxelCache.castsAo(state, level, scratchBlockPos)) continue;

                    // Voxel center → world coords. Float precision preserved
                    // through the matrix multiply, so a rotating ship's voxel
                    // centers move along smooth arcs rather than snapping
                    // cell-to-cell.
                    scratch.set(sx + 0.5, sy + 0.5, sz + 0.5);
                    shipToWorld.transformPosition(scratch);

                    appendOccluder(scratch.x, scratch.y, scratch.z, indexForShip(ship.getId()),
                        qx, qy, qz, qw);
                }
            }
        }
    }

    public void appendOccluder(final double worldX, final double worldY, final double worldZ,
        final int shipIndex, final float qx, final float qy, final float qz, final float qw) {
        if (count >= MAX_OCCLUDERS) return;

        final float x = (float) worldX;
        final float y = (float) worldY;
        final float z = (float) worldZ;
        long offset = arenaPtr + (long) count * BYTES_PER_OCCLUDER;
        MemoryUtil.memPutFloat(offset,        x);
        MemoryUtil.memPutFloat(offset + 4,    y);
        MemoryUtil.memPutFloat(offset + 8,    z);
        MemoryUtil.memPutFloat(offset + 12,   (float) shipIndex);
        MemoryUtil.memPutFloat(offset + 16,   qx);
        MemoryUtil.memPutFloat(offset + 20,   qy);
        MemoryUtil.memPutFloat(offset + 24,   qz);
        MemoryUtil.memPutFloat(offset + 28,   qw);

        if (runCount == 0 || runShip[runCount - 1] != shipIndex) {
            runShip[runCount] = shipIndex;
            runStart[runCount] = count;
            runMin[runCount * 3] = runMax[runCount * 3] = x;
            runMin[runCount * 3 + 1] = runMax[runCount * 3 + 1] = y;
            runMin[runCount * 3 + 2] = runMax[runCount * 3 + 2] = z;
            runCount++;
        } else {
            final int r = (runCount - 1) * 3;
            runMin[r] = Math.min(runMin[r], x);
            runMin[r + 1] = Math.min(runMin[r + 1], y);
            runMin[r + 2] = Math.min(runMin[r + 2], z);
            runMax[r] = Math.max(runMax[r], x);
            runMax[r + 1] = Math.max(runMax[r + 1], y);
            runMax[r + 2] = Math.max(runMax[r + 2], z);
        }
        count++;
        runEnd[runCount - 1] = count;
    }

    /**
     * Gives each run the lowest slot that no run within {@link #AO_SLOT_SEPARATION}
     * holds. With all of them held, which takes four ships within a few blocks of
     * each other, it takes the slot whose nearest holder is farthest away; where
     * two same-slot ships are both in reach, the fragment shader shades the one
     * the slot passed over itself, which is slower but just as exact.
     */
    private void colourRuns() {
        for (int r = 0; r < runCount; r++) {
            int used = 0;
            Arrays.fill(slotNearest, Float.POSITIVE_INFINITY);
            for (int s = 0; s < r; s++) {
                final float gap = runGap(r, s);
                if (gap < AO_SLOT_SEPARATION) {
                    used |= 1 << runSlot[s];
                    slotNearest[runSlot[s]] = Math.min(slotNearest[runSlot[s]], gap);
                }
            }
            int slot = Integer.numberOfTrailingZeros(~used);
            if (slot >= AO_SLOTS) {
                slot = 0;
                for (int k = 1; k < AO_SLOTS; k++) {
                    if (slotNearest[k] > slotNearest[slot]) slot = k;
                }
            }
            runSlot[r] = slot;
        }
    }

    /** Distance between the AABBs of runs a and b, 0 where they overlap. */
    private float runGap(final int a, final int b) {
        float sq = 0.0f;
        for (int axis = 0; axis < 3; axis++) {
            final float gap = Math.max(Math.max(
                runMin[a * 3 + axis] - runMax[b * 3 + axis],
                runMin[b * 3 + axis] - runMax[a * 3 + axis]), 0.0f);
            sq += gap * gap;
        }
        return (float) Math.sqrt(sq);
    }

    /** Writes the directory after the last voxel; see the class comment for its layout. */
    private void writeDirectory() {
        colourRuns();
        final long header = arenaPtr + (long) count * BYTES_PER_OCCLUDER;
        for (int axis = 0; axis < 3; axis++) {
            float lo = Float.POSITIVE_INFINITY;
            float hi = Float.NEGATIVE_INFINITY;
            for (int r = 0; r < runCount; r++) {
                lo = Math.min(lo, runMin[r * 3 + axis]);
                hi = Math.max(hi, runMax[r * 3 + axis]);
            }
            MemoryUtil.memPutFloat(header + axis * 4L, lo);
            MemoryUtil.memPutFloat(header + 16 + axis * 4L, hi);
        }
        MemoryUtil.memPutFloat(header + 12, runCount);
        for (int r = 0; r < runCount; r++) {
            final long entry = header + (long) (r + 1) * BYTES_PER_OCCLUDER;
            for (int axis = 0; axis < 3; axis++) {
                MemoryUtil.memPutFloat(entry + axis * 4L, runMin[r * 3 + axis]);
                MemoryUtil.memPutFloat(entry + 16 + axis * 4L, runMax[r * 3 + axis]);
            }
            MemoryUtil.memPutFloat(entry + 12, runStart[r]);
            MemoryUtil.memPutFloat(entry + 28, runEnd[r] + 65536 * runSlot[r]);
        }
        directoryTexels = 2 + 2 * runCount + writeGrid(header + (long) (runCount + 1) * BYTES_PER_OCCLUDER);
        lodTexel = 2 * count + directoryTexels;
        MemoryUtil.memPutFloat(header + 28, lodTexel);
        lod.write(arenaPtr + (long) lodTexel * BYTES_PER_TEXEL);
        directoryTexels += VsShipAoLod.TEXELS;
    }

    /** Writes the crowd grid at {@code at}; see the class comment. Returns the texels written. */
    private int writeGrid(final long at) {
        final float[] span = new float[3];
        for (int axis = 0; axis < 3; axis++) {
            float min = Float.POSITIVE_INFINITY;
            float max = Float.NEGATIVE_INFINITY;
            for (int r = 0; r < runCount; r++) {
                min = Math.min(min, runMin[r * 3 + axis]);
                max = Math.max(max, runMax[r * 3 + axis]);
            }
            gridLo[axis] = min - AO_SHADE_REACH;
            span[axis] = max - min + 2.0f * AO_SHADE_REACH;
        }
        float cell = 1.0f;
        int cells;
        int entries;
        while (true) {
            cells = 1;
            for (int axis = 0; axis < 3; axis++) {
                gridDims[axis] = Math.max(1, (int) Math.ceil(span[axis] / cell));
                cells *= gridDims[axis];
            }
            entries = 0;
            if (cells <= MAX_GRID_CELLS) {
                // Counts per cell and records each (run, cell) pair as it goes: when this size fits, the lists
                // are filled from the pairs without walking the cells again. Past the entry cap this size is
                // too fine whatever the rest add, so the count stops there.
                Arrays.fill(cellCounts, 0, cells, 0);
                for (int r = 0; r < runCount && entries <= MAX_GRID_ENTRIES; r++) {
                    pairStart[r] = entries;
                    entries += visitCells(r, cell, entries);
                }
            }
            if (cells <= MAX_GRID_CELLS && entries <= MAX_GRID_ENTRIES) break;
            cell *= 1.5f;
        }
        pairStart[runCount] = entries;

        int first = 0;
        for (int c = 0; c < cells; c++) {
            cellFirst[c] = first;
            cellNext[c] = first;
            first += cellCounts[c];
        }
        final int listTexel = 2 + cells;
        final long listBase = at + (long) listTexel * BYTES_PER_TEXEL;
        // Each list entry is a copy of the run's two directory texels, so the shader reads it in one step.
        // Filling run by run keeps each cell's runs in ascending order, as a scan of all of them visits them.
        for (int r = 0; r < runCount; r++) {
            final long entry = directoryEntry(r);
            final long e0 = MemoryUtil.memGetLong(entry);
            final long e1 = MemoryUtil.memGetLong(entry + 8);
            final long e2 = MemoryUtil.memGetLong(entry + 16);
            final long e3 = MemoryUtil.memGetLong(entry + 24);
            for (int k = pairStart[r], end = pairStart[r + 1]; k < end; k++) {
                final long dst = listBase + 2L * BYTES_PER_TEXEL * cellNext[pairCell[k]]++;
                MemoryUtil.memPutLong(dst, e0);
                MemoryUtil.memPutLong(dst + 8, e1);
                MemoryUtil.memPutLong(dst + 16, e2);
                MemoryUtil.memPutLong(dst + 24, e3);
            }
        }
        final long cellBase = at + 2L * BYTES_PER_TEXEL;
        for (int c = 0; c < cells; c++) {
            final long texel = cellBase + (long) c * BYTES_PER_TEXEL;
            MemoryUtil.memPutFloat(texel, cellFirst[c]);
            MemoryUtil.memPutFloat(texel + 4, cellCounts[c]);
            MemoryUtil.memPutLong(texel + 8, 0L);
        }

        MemoryUtil.memPutFloat(at, gridLo[0]);
        MemoryUtil.memPutFloat(at + 4, gridLo[1]);
        MemoryUtil.memPutFloat(at + 8, gridLo[2]);
        MemoryUtil.memPutFloat(at + 12, 1.0f / cell);
        MemoryUtil.memPutFloat(at + 16, gridDims[0]);
        MemoryUtil.memPutFloat(at + 20, gridDims[1]);
        MemoryUtil.memPutFloat(at + 24, gridDims[2]);
        MemoryUtil.memPutFloat(at + 28, listTexel);
        return listTexel + 2 * entries;
    }

    /**
     * Visits every cell whose box comes within the reach of run r's AABB, widened by a hundredth of a block so float rounding
     * can only ever list a run in a cell too many: the fragment still tests the run's AABB against its own
     * position, so an extra listing costs a test and never changes a result. Adds one to each cell's count and
     * records the cell as pair {@code base + i} of {@link #pairCell} (while within {@link #MAX_GRID_ENTRIES}).
     * Returns the cells visited.
     */
    private int visitCells(final int r, final float cell, final int base) {
        final float reach = AO_SHADE_REACH + GRID_MARGIN;
        final int x0 = cellFrom(r, 0, cell, reach), x1 = cellTo(r, 0, cell, reach);
        final int y0 = cellFrom(r, 1, cell, reach), y1 = cellTo(r, 1, cell, reach);
        final int z0 = cellFrom(r, 2, cell, reach), z1 = cellTo(r, 2, cell, reach);
        // The squared gap to a cell is the sum of one per axis, so each axis' are worked out once for the run's
        // range. A row or plane whose own gaps already reach the limit is skipped whole: the gaps are never
        // negative and rounding is monotone, so no cell in it can come in under (the result is exactly what
        // testing every cell gives).
        final float limit = reach * reach;
        for (int x = x0; x <= x1; x++) gapX[x - x0] = gapSq(r, 0, gridLo[0] + x * cell, cell);
        for (int y = y0; y <= y1; y++) gapY[y - y0] = gapSq(r, 1, gridLo[1] + y * cell, cell);
        for (int z = z0; z <= z1; z++) gapZ[z - z0] = gapSq(r, 2, gridLo[2] + z * cell, cell);
        int visited = 0;
        for (int z = z0; z <= z1; z++) {
            final float gz = gapZ[z - z0];
            if (gz >= limit) continue;
            for (int y = y0; y <= y1; y++) {
                final float gy = gapY[y - y0];
                if (gy + gz >= limit) continue;
                for (int x = x0; x <= x1; x++) {
                    final float sq = gapX[x - x0] + gy + gz;
                    if (sq >= limit) continue;
                    final int c = x + gridDims[0] * (y + gridDims[1] * z);
                    cellCounts[c]++;
                    final int k = base + visited++;
                    if (k < MAX_GRID_ENTRIES) pairCell[k] = c;
                }
            }
        }
        return visited;
    }

    private int cellFrom(final int r, final int axis, final float cell, final float reach) {
        return Math.max(0, (int) Math.floor((runMin[r * 3 + axis] - reach - gridLo[axis]) / cell));
    }

    private int cellTo(final int r, final int axis, final float cell, final float reach) {
        return Math.min(gridDims[axis] - 1, (int) Math.floor((runMax[r * 3 + axis] + reach - gridLo[axis]) / cell));
    }

    /** Address of run r's two directory texels, written by writeDirectory before the grid. */
    private long directoryEntry(final int r) {
        return arenaPtr + (long) count * BYTES_PER_OCCLUDER + (long) (r + 1) * BYTES_PER_OCCLUDER;
    }

    /** Squared gap along one axis between run r's AABB and the cell starting at {@code cellMin}. */
    private float gapSq(final int r, final int axis, final float cellMin, final float cell) {
        final float gap = Math.max(Math.max(cellMin - runMax[r * 3 + axis],
            runMin[r * 3 + axis] - (cellMin + cell)), 0.0f);
        return gap * gap;
    }

    public void upload() {
        ensureGlObjects();
        if (count > 0 && count == uploadedCount && currentByteSize > 0 && sameAsUploaded()) {
            // Same voxels as the buffer holds: the directory and grid derive from them alone, so both are as
            // uploaded too. The LOD block moves on separately, in refreshLod.
            return;
        }
        facesByShip.clear();
        if (count > 0) {
            writeDirectory();
        }
        int needed = Math.max(BYTES_PER_OCCLUDER,
            count > 0 ? (2 * count + directoryTexels) * BYTES_PER_TEXEL : 0);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        boolean orphaned = currentByteSize != needed;
        if (orphaned || count > 0) {
            GL15.nglBufferData(GL31.GL_TEXTURE_BUFFER, needed, arenaPtr, GL15.GL_DYNAMIC_DRAW);
            currentByteSize = needed;
        }
        MemoryUtil.memCopy(arenaPtr, uploadedPtr, (long) count * BYTES_PER_OCCLUDER);
        uploadedCount = count;
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        if (orphaned) {
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buffer);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
    }

    private boolean sameAsUploaded() {
        final long bytes = (long) count * BYTES_PER_OCCLUDER;
        for (long at = 0; at < bytes; at += 8) {
            if (MemoryUtil.memGetLong(arenaPtr + at) != MemoryUtil.memGetLong(uploadedPtr + at)) return false;
        }
        return true;
    }

    /**
     * Moves the AO distance tiers on to this frame (see {@link VsShipAoLod}) and uploads just their block. Runs every
     * frame after {@link #upload}, including frames that reuse the last upload as it is.
     */
    public void refreshLod(final double camX, final double camY, final double camZ, final float pixelDistance,
        final float mergeDistance) {
        final boolean cells = stepLod(camX, camY, camZ, pixelDistance, mergeDistance, System.nanoTime());
        if (count == 0 || buffer == 0) return;
        // Most frames move only the camera and frame number in the header; the cells change while the camera
        // crosses a cell or a fade runs.
        final int texels = cells ? VsShipAoLod.TEXELS : VsShipAoLod.HEADER_TEXELS;
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER, (long) lodTexel * BYTES_PER_TEXEL,
            (long) texels * BYTES_PER_TEXEL, arenaPtr + (long) lodTexel * BYTES_PER_TEXEL);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
    }

    /**
     * {@link #refreshLod} without the upload: steps the tiers and rewrites their block in the arena, the cells only
     * when they changed (the arena keeps the last ones written: here, or in full by {@link #writeDirectory}).
     *
     * @return whether the cells were rewritten
     */
    boolean stepLod(final double camX, final double camY, final double camZ, final float pixelDistance,
        final float mergeDistance, final long nanos) {
        final boolean cells = lod.step(camX, camY, camZ, pixelDistance, mergeDistance, nanos);
        if (count == 0) return cells;
        final long at = arenaPtr + (long) lodTexel * BYTES_PER_TEXEL;
        if (cells) lod.write(at);
        else lod.writeHeader(at);
        return cells;
    }

    public void bind(int textureUnit) {
        ensureGlObjects();
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + textureUnit);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
    }

    private void ensureGlObjects() {
        if (buffer == 0) {
            buffer = GL15.glGenBuffers();
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        }
        if (texture == 0) {
            texture = GL11.glGenTextures();
            // glGenBuffers only reserves a name; the buffer object itself does not exist until the
            // name is first bound, and glTexBuffer against a name that is not yet a buffer object
            // raises GL_INVALID_OPERATION. Bind once here so the association below is valid.
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buffer);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
    }
}
