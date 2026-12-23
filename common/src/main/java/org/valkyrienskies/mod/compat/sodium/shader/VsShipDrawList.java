package org.valkyrienskies.mod.compat.sodium.shader;

import java.nio.ByteBuffer;
import org.joml.Matrix4dc;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;

/**
 * The draws of many ships as one indirect draw, for either Sodium generation's ShipIndirectDraw: what differs from ship to
 * ship is an entry in a shader storage buffer, and each command, a run of quads, names its ship's entry by its base
 * instance (VsShipDraws in chunk/ship.vsh).
 *
 * <p>There are two lists of commands: sides of ships with another ship in front of them
 * ({@link VsShipOccluderList#facesShaded}), which take ship AO, and all others, which nothing shades and which a much
 * smaller program can draw.
 *
 * <p>Needs OpenGL 4.3 and gl_BaseInstance (4.6 or ARB_shader_draw_parameters). {@link #isAvailable} says no without them,
 * and ships are drawn one by one.
 */
public final class VsShipDrawList {
    /** Where the ship program expects its entries (VsShipDraws in chunk/ship.vsh). */
    private static final int BINDING = 6;
    /** Three rows of the ship's transform, the region offset, and (ship index, AO sides, region, time): std430, five vec4. */
    private static final int BYTES_PER_ENTRY = 80;
    /** count, instances, first index, base vertex, base instance. */
    private static final int BYTES_PER_COMMAND = 20;

    /** The two lists: with ship AO, and without. */
    public static final int SHADED = 0, PLAIN = 1;
    /** ModelQuadFacing (+x +y +z -x -y -z, unassigned) as bits of VsShipOccluderList.facesShaded. A quad that faces no
     *  axis counts as shaded when any side is. */
    private static final int[] SIDE_BITS = {1 << 5, 1 << 1, 1 << 3, 1 << 4, 1, 1 << 2, 63};

    private static Boolean available;

    private ByteBuffer entries = MemoryUtil.memAlloc(64 * BYTES_PER_ENTRY);
    private final ByteBuffer[] commands = {MemoryUtil.memAlloc(256 * BYTES_PER_COMMAND),
        MemoryUtil.memAlloc(512 * BYTES_PER_COMMAND)};
    private final int[] commandCount = new int[2];
    /** Entry and end vertex of each list's last command, to join the next one to. */
    private final int[] lastEntry = {-1, -1}, lastEnd = new int[2];
    private int entryCount;
    private int longest;
    private int entryBuffer;
    private int commandBuffer;

    private final float[] ship = new float[12];
    private int shipIndex;
    private int shipAoFaces;

    /** Render thread only: whether this GL context can draw ships this way. */
    public static boolean isAvailable() {
        if (available == null) {
            final GLCapabilities caps = GL.getCapabilities();
            available = caps.OpenGL43 && (caps.OpenGL46 || caps.GL_ARB_shader_draw_parameters)
                && GL11.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) > 0
                && GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > BINDING;
            org.slf4j.LoggerFactory.getLogger("VS2").info("Ships are drawn {}", available ? "together, indirectly"
                : "one by one: indirect drawing needs OpenGL 4.3 with ARB_shader_draw_parameters");
        }
        return available;
    }

    public void clear() {
        entryCount = 0;
        longest = 0;
        commandCount[SHADED] = commandCount[PLAIN] = 0;
        lastEntry[SHADED] = lastEntry[PLAIN] = -1;
    }

    /** The next ship: its local to camera-origin-relative world transform, occluder index and AO sides. */
    public void ship(final Matrix4dc m, final int index, final int aoFaces) {
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 4; column++) ship[row * 4 + column] = (float) m.get(column, row);
        }
        shipIndex = index;
        shipAoFaces = aoFaces;
    }

    /**
     * Starts the entry of one render region of the ship, which the draws that follow use.
     *
     * @param region Sodium 0.9's number for the region and {@code time} how old it is, for the sections' fade-in
     */
    public void region(final float x, final float y, final float z, final int region, final int time) {
        entries = room(entries, entryCount * BYTES_PER_ENTRY, BYTES_PER_ENTRY);
        final long entry = MemoryUtil.memAddress0(entries) + (long) entryCount * BYTES_PER_ENTRY;
        for (int i = 0; i < 12; i++) MemoryUtil.memPutFloat(entry + i * 4L, ship[i]);
        MemoryUtil.memPutFloat(entry + 48, x);
        MemoryUtil.memPutFloat(entry + 52, y);
        MemoryUtil.memPutFloat(entry + 56, z);
        MemoryUtil.memPutFloat(entry + 60, 0.0f);
        MemoryUtil.memPutInt(entry + 64, shipIndex);
        MemoryUtil.memPutInt(entry + 68, shipAoFaces);
        MemoryUtil.memPutInt(entry + 72, region);
        MemoryUtil.memPutInt(entry + 76, time);
        entryCount++;
    }

    /** A run of quads of the current region that face one way: indices, and the first vertex in the vertex buffer. */
    public void draw(final int facing, final int count, final int base) {
        final int list = (SIDE_BITS[facing] & shipAoFaces) != 0 ? SHADED : PLAIN;
        final int entry = entryCount - 1;
        final int at = commandCount[list] * BYTES_PER_COMMAND;
        // Six indices to a quad's four vertices. Runs that follow each other in the buffer are one draw.
        final int end = base + count / 6 * 4;
        if (lastEntry[list] == entry && lastEnd[list] == base) {
            final long last = MemoryUtil.memAddress0(commands[list]) + at - BYTES_PER_COMMAND;
            final int joined = MemoryUtil.memGetInt(last) + count;
            MemoryUtil.memPutInt(last, joined);
            longest = Math.max(longest, joined);
            lastEnd[list] = end;
            return;
        }
        commands[list] = room(commands[list], at, BYTES_PER_COMMAND);
        final long command = MemoryUtil.memAddress0(commands[list]) + at;
        MemoryUtil.memPutInt(command, count);
        MemoryUtil.memPutInt(command + 4, 1);
        // The shared quad indices, which every unsorted draw takes from the start.
        MemoryUtil.memPutInt(command + 8, 0);
        MemoryUtil.memPutInt(command + 12, base);
        MemoryUtil.memPutInt(command + 16, entry);
        commandCount[list]++;
        longest = Math.max(longest, count);
        lastEntry[list] = entry;
        lastEnd[list] = end;
    }

    public boolean isEmpty(final int list) {
        return commandCount[list] == 0;
    }

    /** The indices the longest draw takes, which the shared index buffer has to hold. */
    public int longestDraw() {
        return longest;
    }

    /** Hands the ships and both lists to the GPU. */
    public void upload() {
        if (entryCount == 0) return;
        if (entryBuffer == 0) {
            entryBuffer = GL15.glGenBuffers();
            commandBuffer = GL15.glGenBuffers();
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, entryBuffer);
        GL15.nglBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long) entryCount * BYTES_PER_ENTRY,
            MemoryUtil.memAddress0(entries), GL15.GL_STREAM_DRAW);
        final long shaded = (long) commandCount[SHADED] * BYTES_PER_COMMAND, plain = (long) commandCount[PLAIN] * BYTES_PER_COMMAND;
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commandBuffer);
        GL15.nglBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, shaded + plain, 0L, GL15.GL_STREAM_DRAW);
        if (shaded > 0) GL15.nglBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 0L, shaded, MemoryUtil.memAddress0(commands[SHADED]));
        if (plain > 0) GL15.nglBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, shaded, plain, MemoryUtil.memAddress0(commands[PLAIN]));
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
    }

    /** Draws one of the lists. The program that goes with it is bound, and a vertex array with the shared quad indices. */
    public void draw(final int list) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BINDING, entryBuffer);
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commandBuffer);
        try {
            GL43.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT,
                list == SHADED ? 0L : (long) commandCount[SHADED] * BYTES_PER_COMMAND, commandCount[list], 0);
        } finally {
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BINDING, 0);
        }
    }

    /** Gives the GPU buffers back; they are made again when next needed. */
    public void deleteBuffers() {
        if (entryBuffer != 0) GL15.glDeleteBuffers(new int[] {entryBuffer, commandBuffer});
        entryBuffer = commandBuffer = 0;
    }

    /** For good: the memory the lists are built in too. */
    public void delete() {
        deleteBuffers();
        MemoryUtil.memFree(entries);
        for (final ByteBuffer list : commands) MemoryUtil.memFree(list);
    }

    private static ByteBuffer room(final ByteBuffer buffer, final int used, final int more) {
        if (used + more <= buffer.capacity()) return buffer;
        return MemoryUtil.memRealloc(buffer, Math.max(used + more, buffer.capacity() * 2));
    }
}
