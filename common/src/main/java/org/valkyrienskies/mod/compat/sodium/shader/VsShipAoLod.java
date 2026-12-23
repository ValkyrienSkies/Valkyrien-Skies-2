package org.valkyrienskies.mod.compat.sodium.shader;

import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;

/**
 * The distance tiers of ship AO (see the "Distance tiers" notes in include/vs_ship_ao.glsl): which tier each point
 * takes, as the LOD block {@link VsShipOccluderList} appends to the occluder list. Layout from its first texel L:
 * <pre>
 *   L:     vec4(camera position, frame number)
 *   L+1:   vec4(pixel distance, dither band, merge distance, merge band)
 *   L+2:   vec4(crossfade grid min cell, cell size)
 *   L+3:   vec4(grid cells along x, y, z, 0)
 *   L+4+c: vec4(vertex-tier weight, its min and max over the cell and its 26 neighbours, 0)
 * </pre>
 *
 * <p>The crossfade grid is a cube of {@link #DIMS} cells around the camera's. Each cell holds a tier, per pixel or
 * per vertex, and a fade towards it. A cell switches to the vertex tier once its centre is more than the pixel
 * distance plus {@link #HYSTERESIS} away, and back once it is closer than the pixel distance less that, so standing
 * near the boundary flickers nothing; the switch then fades over {@link #FADE_SECONDS}. Cells new to the grid (the
 * first frame, a teleport, the grid's far edge as the camera moves) take their tier at once. The outermost ring is
 * held at the vertex tier, so a fragment outside the grid, which the shaders treat as vertex tier, never borders a
 * cell that disagrees with it. Cells are big enough ({@link #MIN_CELL}) that every fragment of a triangle lies in a
 * neighbour of each vertex's cell, which is what the neighbourhood min and max are for.
 */
public final class VsShipAoLod {
    /** Grid cells along each axis. */
    public static final int DIMS = 12;
    /** Texels before the cells: camera, distances, grid placement. */
    public static final int HEADER_TEXELS = 4;
    /** Texels the block takes. */
    public static final int TEXELS = HEADER_TEXELS + DIMS * DIMS * DIMS;
    private static final int CELLS = DIMS * DIMS * DIMS;
    private static final float HYSTERESIS = 2.0f;
    /** Width of the dithered transition past the pixel distance. */
    private static final float DITHER_BAND = 3.0f;
    /** Width of the blend from merged to slot-only vertex AO past the merge distance. */
    private static final float MERGE_BAND = 4.0f;
    private static final float FADE_SECONDS = 0.25f;
    /** Several times a triangle's reach (the shaders' VSAO_TRIANGLE_REACH, 1.5). */
    private static final float MIN_CELL = 4.0f;
    /** Tier in the map values: a cell's fade plus this when it is switching to, or in, the vertex tier. */
    private static final float VERTEX_TIER = 2.0f;

    /** Each cell's tier and fade in one number (see VERTEX_TIER), or NEW for one the grid did not hold last time. */
    private float[] cells = newCells();
    private float[] nextCells = newCells();
    private static final float NEW = -1.0f;
    /** Whether nothing was changing after the last step: then it stays so for as long as the camera does. */
    private boolean settled;
    private final float[] weight = new float[CELLS];
    /** Scratch for {@link #write}'s neighbourhood min and max, one axis at a time. */
    private final float[] minA = new float[CELLS];
    private final float[] maxA = new float[CELLS];
    private final float[] minB = new float[CELLS];
    private final float[] maxB = new float[CELLS];
    private float cellSize = 0.0f;
    private final int[] gridMin = new int[3];
    private final float[] camera = new float[3];
    private float pixelDistance;
    private float mergeDistance;
    private long lastNanos = Long.MIN_VALUE;
    private double lastX, lastY, lastZ;
    private float lastPixelDistance;
    private int frame;

    /**
     * Moves the grid to the camera and every cell's fade on by the time since the last call.
     *
     * @return whether any cell's weight, or the grid's placement, changed: if not, only the header texels need
     *     writing ({@link #writeHeader}), the cells are as the last {@link #write} left them
     */
    public boolean step(final double camX, final double camY, final double camZ, final float pixelDistance,
        final float mergeDistance, final long nanos) {
        this.pixelDistance = pixelDistance;
        this.mergeDistance = mergeDistance;
        camera[0] = (float) camX;
        camera[1] = (float) camY;
        camera[2] = (float) camZ;
        frame++;
        // The interior reaches at least 4 cells from the camera on every axis (one ring is held at the vertex
        // tier, and the camera's cell is off centre), and a pixel-tier cell's points lie within the pixel distance
        // plus the hysteresis plus half a cell diagonal of it; 3 cells per that keeps them all inside.
        final float size = Math.max(MIN_CELL, (Math.max(pixelDistance, 0.0f) + HYSTERESIS) / 3.0f);
        if (settled && camX == lastX && camY == lastY && camZ == lastZ && pixelDistance == lastPixelDistance) {
            lastNanos = nanos;
            return false;
        }
        lastX = camX;
        lastY = camY;
        lastZ = camZ;
        lastPixelDistance = pixelDistance;
        boolean changed = false;
        if (size != cellSize) {
            cellSize = size;
            Arrays.fill(cells, NEW);
            changed = true;
        }
        final float fadeStep = lastNanos == Long.MIN_VALUE ? 1.0f
            : Math.min((nanos - lastNanos) * 1.0e-9f, 0.1f) / FADE_SECONDS;
        lastNanos = nanos;
        // How far the grid moved, in cells: a cell is found that much further on in the last grid.
        final int[] moved = {0, 0, 0};
        for (int axis = 0; axis < 3; axis++) {
            final int min = (int) Math.floor(camera(axis, camX, camY, camZ) / size) - DIMS / 2;
            if (min != gridMin[axis]) changed = true;
            moved[axis] = min - gridMin[axis];
            gridMin[axis] = min;
        }

        for (int z = 0; z < DIMS; z++) {
            for (int y = 0; y < DIMS; y++) {
                for (int x = 0; x < DIMS; x++) {
                    final int cell = x + DIMS * (y + DIMS * z);
                    boolean vertexTier;
                    float fade;
                    if (x == 0 || y == 0 || z == 0 || x == DIMS - 1 || y == DIMS - 1 || z == DIMS - 1) {
                        vertexTier = true;
                        fade = 1.0f;
                    } else {
                        final double dx = (gridMin[0] + x + 0.5) * size - camX;
                        final double dy = (gridMin[1] + y + 0.5) * size - camY;
                        final double dz = (gridMin[2] + z + 0.5) * size - camZ;
                        final double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        final float state = cellBefore(x + moved[0], y + moved[1], z + moved[2]);
                        if (state == NEW) {
                            vertexTier = dist > pixelDistance;
                            fade = vertexTier ? 1.0f : 0.0f;
                            changed = true;
                        } else {
                            vertexTier = state >= VERTEX_TIER;
                            fade = vertexTier ? state - VERTEX_TIER : state;
                            if (vertexTier && dist < pixelDistance - HYSTERESIS) vertexTier = false;
                            else if (!vertexTier && dist > pixelDistance + HYSTERESIS) vertexTier = true;
                            fade = vertexTier ? Math.min(1.0f, fade + fadeStep) : Math.max(0.0f, fade - fadeStep);
                            if ((vertexTier ? fade + VERTEX_TIER : fade) != state) changed = true;
                        }
                    }
                    nextCells[cell] = vertexTier ? fade + VERTEX_TIER : fade;
                    weight[cell] = fade;
                }
            }
        }
        final float[] swap = cells;
        cells = nextCells;
        nextCells = swap;
        settled = !changed;
        return changed;
    }

    private float cellBefore(final int x, final int y, final int z) {
        if (x < 0 || y < 0 || z < 0 || x >= DIMS || y >= DIMS || z >= DIMS) return NEW;
        return cells[x + DIMS * (y + DIMS * z)];
    }

    private static float[] newCells() {
        final float[] cells = new float[CELLS];
        Arrays.fill(cells, NEW);
        return cells;
    }

    private static double camera(final int axis, final double x, final double y, final double z) {
        return axis == 0 ? x : axis == 1 ? y : z;
    }

    /** Writes the block's header texels, as of the last {@link #step}, at {@code at}. */
    public void writeHeader(final long at) {
        MemoryUtil.memPutFloat(at, camera[0]);
        MemoryUtil.memPutFloat(at + 4, camera[1]);
        MemoryUtil.memPutFloat(at + 8, camera[2]);
        MemoryUtil.memPutFloat(at + 12, frame & 0xFFFF);
        MemoryUtil.memPutFloat(at + 16, pixelDistance);
        MemoryUtil.memPutFloat(at + 20, DITHER_BAND);
        MemoryUtil.memPutFloat(at + 24, mergeDistance);
        MemoryUtil.memPutFloat(at + 28, MERGE_BAND);
        MemoryUtil.memPutFloat(at + 32, gridMin[0]);
        MemoryUtil.memPutFloat(at + 36, gridMin[1]);
        MemoryUtil.memPutFloat(at + 40, gridMin[2]);
        MemoryUtil.memPutFloat(at + 44, cellSize);
        MemoryUtil.memPutFloat(at + 48, DIMS);
        MemoryUtil.memPutFloat(at + 52, DIMS);
        MemoryUtil.memPutFloat(at + 56, DIMS);
        MemoryUtil.memPutFloat(at + 60, 0.0f);
    }

    /** Writes the whole block, as of the last {@link #step}, at {@code at}. */
    public void write(final long at) {
        writeHeader(at);
        // Min and max over each cell and its 26 neighbours, one axis at a time (x, then y, then z): the 3x3x3 box is
        // the product of three 3-wide runs. Outside the grid is the vertex tier, weight 1; a run off the grid's end
        // on one axis is off it for the whole plane, so taking 1 there per axis gives what the box would.
        neighbourhood(weight, weight, minA, maxA, 1);
        neighbourhood(minA, maxA, minB, maxB, DIMS);
        neighbourhood(minB, maxB, minA, maxA, DIMS * DIMS);
        long texel = at + (long) HEADER_TEXELS * 16;
        for (int c = 0; c < CELLS; c++) {
            MemoryUtil.memPutFloat(texel, weight[c]);
            MemoryUtil.memPutFloat(texel + 4, minA[c]);
            MemoryUtil.memPutFloat(texel + 8, maxA[c]);
            MemoryUtil.memPutFloat(texel + 12, 0.0f);
            texel += 16;
        }
    }

    /** Min and max of each cell and its two neighbours {@code stride} apart (one grid axis); outside counts 1. */
    private static void neighbourhood(final float[] minIn, final float[] maxIn, final float[] minOut,
        final float[] maxOut, final int stride) {
        for (int c = 0; c < CELLS; c++) {
            final int along = c / stride % DIMS;
            float min = minIn[c];
            float max = maxIn[c];
            if (along > 0) {
                min = Math.min(min, minIn[c - stride]);
                max = Math.max(max, maxIn[c - stride]);
            } else {
                min = Math.min(min, 1.0f);
                max = 1.0f;
            }
            if (along < DIMS - 1) {
                min = Math.min(min, minIn[c + stride]);
                max = Math.max(max, maxIn[c + stride]);
            } else {
                min = Math.min(min, 1.0f);
                max = 1.0f;
            }
            minOut[c] = min;
            maxOut[c] = max;
        }
    }
}
