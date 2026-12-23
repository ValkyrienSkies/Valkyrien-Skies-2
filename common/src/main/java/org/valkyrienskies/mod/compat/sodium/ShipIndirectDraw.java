package org.valkyrienskies.mod.compat.sodium;

import java.nio.ByteBuffer;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.DrawCommandList;
import me.jellysquid.mods.sodium.client.gl.device.MultiDrawBatch;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlTessellation;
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
 * Draws many ships with one call: every ship's vertices are in one buffer ({@link ShipRegionArenas}), what differs from
 * ship to ship is in a shader storage buffer, and an indirect command per run of quads names its ship's entry by its base
 * instance. Drawn one by one, each ship costs the driver a vertex array, a program check, some eight uniforms and a draw.
 *
 * <p>Sodium still culls each ship and builds its draws. While {@link #collecting}, DefaultChunkRenderer.render runs as
 * usual for each ship but its uniforms and its draw land here instead of in GL (MixinDefaultChunkRenderer, ShipThing).
 *
 * <p>The draws go into two lists: sides of ships with another ship in front of them (VsShipOccluderList.facesShaded),
 * which take ship AO, and all others, which nothing shades and which a much smaller program can draw. {@link #upload} once,
 * then {@link #draw} each list with its program bound.
 *
 * <p>Needs OpenGL 4.3 and gl_BaseInstance (4.6 or ARB_shader_draw_parameters). {@link #isAvailable} says no without them,
 * and ships are drawn one by one.
 */
public final class ShipIndirectDraw {
    /** Where the ship program expects its entries (VsShipDraws in chunk/ship.vsh). */
    private static final int BINDING = 6;
    /** Three rows of the ship's transform, the region offset, and (ship index, AO sides, 0, 0): std430, five vec4. */
    private static final int BYTES_PER_ENTRY = 80;
    /** count, instances, first index, base vertex, base instance. */
    private static final int BYTES_PER_COMMAND = 20;

    private static Boolean available;
    private static boolean collecting;

    private static ByteBuffer entries = MemoryUtil.memAlloc(64 * BYTES_PER_ENTRY);
    /** The two lists: with ship AO, and without. */
    public static final int SHADED = 0, PLAIN = 1;
    private static final ByteBuffer[] commands = {MemoryUtil.memAlloc(256 * BYTES_PER_COMMAND),
        MemoryUtil.memAlloc(512 * BYTES_PER_COMMAND)};
    private static final int[] commandCount = new int[2];
    /** Entry and end vertex of each list's last command, to join the next one to. */
    private static final int[] lastEntry = new int[2], lastEnd = new int[2];
    private static int entryCount;
    /** The side each draw in Sodium's batch is of, as an index into {@link #SIDE_BITS}, while they are being built. */
    private static final byte[] sides = new byte[8 * 256];
    private static int sidesKnown;
    /** ModelQuadFacing (+x +y +z -x -y -z, unassigned) as bits of VsShipOccluderList.facesShaded. A quad that faces no
     *  axis counts as shaded when any side is. */
    private static final int[] SIDE_BITS = {1 << 5, 1 << 1, 1 << 3, 1 << 4, 1, 1 << 2, 63};
    private static int entryBuffer;
    private static int commandBuffer;
    private static GlTessellation tessellation;

    // The ship being collected: a new entry is written for each of its regions, which only differ in their offset.
    private static final float[] ship = new float[12];
    private static int shipIndex;
    private static int shipAoFaces;
    private static float offsetX, offsetY, offsetZ;

    private ShipIndirectDraw() {
    }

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

    public static boolean isCollecting() {
        return collecting;
    }

    public static void begin() {
        collecting = true;
        entryCount = 0;
        commandCount[SHADED] = commandCount[PLAIN] = 0;
        lastEntry[SHADED] = lastEntry[PLAIN] = -1;
        sidesKnown = 0;
        tessellation = null;
    }

    /** Sodium is about to append a draw to its batch, which holds {@code size}, for every side in {@code mask}. */
    public static void sides(final int size, final int mask) {
        if (!collecting) return;
        int n = size;
        for (int side = 0; side < SIDE_BITS.length; side++) {
            if ((mask >> side & 1) != 0) sides[n++] = (byte) side;
        }
        sidesKnown = n;
    }

    /** The next ship: its local to camera-origin-relative world transform, occluder index and AO sides. */
    public static void ship(final Matrix4dc m, final int index, final int aoFaces) {
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 4; column++) ship[row * 4 + column] = (float) m.get(column, row);
        }
        shipIndex = index;
        shipAoFaces = aoFaces;
    }

    static void regionOffset(final float x, final float y, final float z) {
        offsetX = x;
        offsetY = y;
        offsetZ = z;
    }

    /** Takes over the draws Sodium built for one region of the current ship. */
    public static void add(final GlTessellation of, final MultiDrawBatch batch) {
        if (tessellation == null) tessellation = of;
        entries = room(entries, entryCount * BYTES_PER_ENTRY, BYTES_PER_ENTRY);
        final long entry = MemoryUtil.memAddress0(entries) + (long) entryCount * BYTES_PER_ENTRY;
        for (int i = 0; i < 12; i++) MemoryUtil.memPutFloat(entry + i * 4L, ship[i]);
        MemoryUtil.memPutFloat(entry + 48, offsetX);
        MemoryUtil.memPutFloat(entry + 52, offsetY);
        MemoryUtil.memPutFloat(entry + 56, offsetZ);
        MemoryUtil.memPutFloat(entry + 60, 0.0f);
        MemoryUtil.memPutInt(entry + 64, shipIndex);
        MemoryUtil.memPutInt(entry + 68, shipAoFaces);
        MemoryUtil.memPutLong(entry + 72, 0L);

        if (sidesKnown != batch.size) {
            throw new IllegalStateException("Sodium built " + batch.size + " draws and named the sides of " + sidesKnown);
        }
        sidesKnown = 0;
        for (int i = 0; i < batch.size; i++) {
            final int list = (SIDE_BITS[sides[i]] & shipAoFaces) != 0 ? SHADED : PLAIN;
            final int count = MemoryUtil.memGetInt(batch.pElementCount + ((long) i << 2));
            final int base = MemoryUtil.memGetInt(batch.pBaseVertex + ((long) i << 2));
            append(list, count, base);
        }
        entryCount++;
    }

    private static void append(final int list, final int count, final int base) {
        final int at = commandCount[list] * BYTES_PER_COMMAND;
        // Six indices to a quad's four vertices. Runs that follow each other in the buffer are one draw.
        final int end = base + count / 6 * 4;
        if (lastEntry[list] == entryCount && lastEnd[list] == base) {
            final long last = MemoryUtil.memAddress0(commands[list]) + at - BYTES_PER_COMMAND;
            MemoryUtil.memPutInt(last, MemoryUtil.memGetInt(last) + count);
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
        MemoryUtil.memPutInt(command + 16, entryCount);
        commandCount[list]++;
        lastEntry[list] = entryCount;
        lastEnd[list] = end;
    }

    public static boolean isEmpty(final int list) {
        return commandCount[list] == 0;
    }

    /** Ends collecting and hands the ships and both lists to the GPU. */
    public static void upload() {
        collecting = false;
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

    /** Draws one of the lists; the program that goes with it is bound. */
    public static void draw(final CommandList commandList, final int list) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BINDING, entryBuffer);
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commandBuffer);
        try (DrawCommandList draw = commandList.beginTessellating(tessellation)) {
            GL43.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT,
                list == SHADED ? 0L : (long) commandCount[SHADED] * BYTES_PER_COMMAND, commandCount[list], 0);
        } finally {
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BINDING, 0);
        }
    }

    /** Done, or failed part way. */
    public static void end() {
        collecting = false;
        tessellation = null;
    }

    public static void delete() {
        if (entryBuffer != 0) GL15.glDeleteBuffers(new int[] {entryBuffer, commandBuffer});
        entryBuffer = commandBuffer = 0;
    }

    private static ByteBuffer room(final ByteBuffer buffer, final int used, final int more) {
        if (used + more <= buffer.capacity()) return buffer;
        return MemoryUtil.memRealloc(buffer, Math.max(used + more, buffer.capacity() * 2));
    }
}
