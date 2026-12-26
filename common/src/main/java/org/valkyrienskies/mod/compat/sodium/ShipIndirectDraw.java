package org.valkyrienskies.mod.compat.sodium;

import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.DrawCommandList;
import me.jellysquid.mods.sodium.client.gl.device.MultiDrawBatch;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlTessellation;
import org.joml.Matrix4dc;
import org.lwjgl.system.MemoryUtil;
import org.valkyrienskies.mod.compat.sodium.shader.VsShipDrawList;

/**
 * Draws many ships with one call ({@link VsShipDrawList}): every ship's vertices are in one buffer
 * ({@link ShipRegionArenas}). Drawn one by one, each ship costs the driver a vertex array, a program check, some eight
 * uniforms and a draw.
 *
 * <p>Sodium still culls each ship and builds its draws. While {@link #collecting}, DefaultChunkRenderer.render runs as
 * usual for each ship but its uniforms and its draw land here instead of in GL (MixinDefaultChunkRenderer, ShipThing).
 * {@link #upload} once, then {@link #draw} each list with its program bound.
 */
public final class ShipIndirectDraw {
    public static final int SHADED = VsShipDrawList.SHADED, PLAIN = VsShipDrawList.PLAIN;

    private static final VsShipDrawList DRAWS = new VsShipDrawList();
    private static boolean collecting;
    /** The side each draw in Sodium's batch is of, a ModelQuadFacing, while they are being built. */
    private static final byte[] sides = new byte[8 * 256];
    private static int sidesKnown;
    private static GlTessellation tessellation;
    private static float offsetX, offsetY, offsetZ;

    private ShipIndirectDraw() {
    }

    public static boolean isAvailable() {
        return VsShipDrawList.isAvailable();
    }

    public static boolean isCollecting() {
        return collecting;
    }

    public static void begin() {
        collecting = true;
        DRAWS.clear();
        sidesKnown = 0;
        tessellation = null;
    }

    /** Sodium is about to append a draw to its batch, which holds {@code size}, for every side in {@code mask}. */
    public static void sides(final int size, final int mask) {
        if (!collecting) return;
        int n = size;
        for (int side = 0; side < 7; side++) {
            if ((mask >> side & 1) != 0) sides[n++] = (byte) side;
        }
        sidesKnown = n;
    }

    /** The next ship; see {@link VsShipDrawList#ship}. */
    public static void ship(final Matrix4dc m, final int index, final int aoFaces) {
        DRAWS.ship(m, index, aoFaces);
    }

    static void regionOffset(final float x, final float y, final float z) {
        offsetX = x;
        offsetY = y;
        offsetZ = z;
    }

    /** Takes over the draws Sodium built for one region of the current ship. */
    public static void add(final GlTessellation of, final MultiDrawBatch batch) {
        if (tessellation == null) tessellation = of;
        if (sidesKnown != batch.size) {
            throw new IllegalStateException("Sodium built " + batch.size + " draws and named the sides of " + sidesKnown);
        }
        sidesKnown = 0;
        DRAWS.region(offsetX, offsetY, offsetZ, 0, 0);
        for (int i = 0; i < batch.size; i++) {
            DRAWS.draw(sides[i], MemoryUtil.memGetInt(batch.pElementCount + ((long) i << 2)),
                MemoryUtil.memGetInt(batch.pBaseVertex + ((long) i << 2)));
        }
    }

    public static boolean isEmpty(final int list) {
        return DRAWS.isEmpty(list);
    }

    /** Ends collecting and hands the ships and both lists to the GPU. */
    public static void upload() {
        collecting = false;
        DRAWS.upload();
    }

    /** Draws one of the lists; the program that goes with it is bound. */
    public static void draw(final CommandList commandList, final int list) {
        try (DrawCommandList draw = commandList.beginTessellating(tessellation)) {
            DRAWS.draw(list);
        }
    }

    /** Done, or failed part way. */
    public static void end() {
        collecting = false;
        tessellation = null;
    }

    public static void delete() {
        DRAWS.deleteBuffers();
    }
}
