package org.valkyrienskies.mod.compat.sodium.shader;

import com.mojang.blaze3d.platform.GlStateManager;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector4dc;
import org.joml.primitives.AABBic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.render.ShipImage;

/**
 * Every ship's blocks that cast AO ({@link VsShipVoxelCache#castsAo}) and where the ships are, in the buffer texture that
 * include/vs_ship_ao.glsl shades from. All of them: a ship is as many bits as its box has blocks, on its own grid, which are
 * uploaded when its blocks change, and a record of where it is, uploaded when it moves.
 *
 * <p>The buffer is texels of four ints, floats by their bits:
 * <pre>
 *   0:               ivec3 the corner of the grid of cells, float 1 / a cell's size
 *   1:               ivec3 cells along x, y and z, the texel the cells start at
 *   2 + 4r:          vec4 ship-to-world rotation of record r, one per ship or piece of a split one
 *   3 + 4r:          ivec3 the block that the centre of the ship's first one is in, the ship's index | strength &lt;&lt; 24
 *   4 + 4r:          vec3 how far into it, float 1 / the ship's scale
 *   5 + 4r:          size x | size y &lt;&lt; 16, size z | cuts &lt;&lt; 16, the texel its bits start at, the texel its cuts start at
 *   cells:           two to a texel: the first of the cell's entries in the list, how many it has
 *   list:            four entries to a texel, each the texel of a ship's record
 *   cuts:            vec4 planes on the ship's grid; a block is there where dot(xyz, block) + w &gt;= 0 for all of them
 *   {@link #bitsStart}: the ships' bits ({@link VsShipVoxelCache.ShipVoxels#aoPtr})
 * </pre>
 * Each cell lists every ship that can shade a triangle with a corner in it.
 *
 * <p>There is room for so many blocks. With more, the AO of the ships farthest from the camera fades out, each ship's as a
 * whole ({@link VsShipBudget}).
 */
public class VsShipOccluderList {
    private static final int TEXEL = 16;
    private static final int RECORD_TEXELS = 4;
    /**
     * How far from a triangle's corner a block that shades it can be: what include/vs_ship_ao.glsl has as VSAO_ALONG both
     * ways along the face, VSAO_TRIANGLE beside that, and VSAO_FRONT in front.
     */
    static final double REACH = 4.0;
    /** Smaller ones list fewer ships for a vertex to go through, but all around each ship are filled in anew whenever one moves. */
    private static final double SMALLEST_CELL = 8.0;
    /** With ships far apart the cells get larger instead of more. */
    private static final int MOST_CELLS = 1 << 16;

    /** A ship, or a piece of one, that casts AO. */
    private static final class Caster {
        final long shipId;
        final int index;
        final VsShipVoxelCache.ShipVoxels voxels;
        /** Of its voxels when this was made: they are rescanned in place. */
        final long version;
        final List<? extends Vector4dc> cuts;
        final Quaterniond turn;
        /** The centre of its first block, and its scale. */
        final Vector3d first = new Vector3d();
        final double scale;
        /** World box around the centres of its blocks. */
        final Vector3d min = new Vector3d(), max = new Vector3d();
        float strength = 1.0f;

        Caster(final long shipId, final int index, final ShipImage image, final VsShipVoxelCache.ShipVoxels voxels) {
            this.shipId = shipId;
            this.index = index;
            this.voxels = voxels;
            version = voxels.version;
            final Matrix4dc shipToWorld = image.shipToWorld();
            cuts = image.planes();
            turn = shipToWorld.getNormalizedRotation(new Quaterniond());
            scale = shipToWorld.getScale(new Vector3d()).x;
            shipToWorld.transformPosition(voxels.minX() + 0.5, voxels.minY() + 0.5, voxels.minZ() + 0.5, first);
            shipToWorld.transformAab(voxels.minX() + 0.5, voxels.minY() + 0.5, voxels.minZ() + 0.5,
                voxels.minX() + voxels.sizeX() - 0.5, voxels.minY() + voxels.sizeY() - 0.5, voxels.minZ() + voxels.sizeZ() - 0.5,
                min, max);
        }

        /** Whether another is in the same place and looks the same from outside. */
        boolean same(final Caster o) {
            return shipId == o.shipId && index == o.index && version == o.version && strength == o.strength
                && scale == o.scale && first.equals(o.first) && turn.equals(o.turn) && cuts.equals(o.cuts);
        }
    }

    /** Where a ship's bits are in the buffer, behind {@link #bitsStart}. */
    private static final class Bits {
        int at;
        int texels;
        long version;
        boolean used;
    }

    private final List<Caster> casters = new ArrayList<>(), uploaded = new ArrayList<>();
    private final Long2ObjectOpenHashMap<Bits> bits = new Long2ObjectOpenHashMap<>();
    private final VsBufferRoom room = new VsBufferRoom();
    /** The texels before the ships' bits, and those for them. */
    private int bitsStart, bitsCapacity;

    /** What this frame has before the bits, and what the buffer has. */
    private final IntArrayList head = new IntArrayList();
    private final IntArrayList uploadedHead = new IntArrayList();
    private final IntArrayList pairs = new IntArrayList(), next = new IntArrayList();
    private long headPtr;
    private int headBytes;

    private int buffer, texture;
    private boolean full;

    /**
     * Per-frame ship id to index, which the shaders tell the ship they draw by: a ship's own AO is baked into its mesh.
     */
    private final Long2IntMap shipIndices = new Long2IntOpenHashMap();
    /** The next index to give out. A ship in several pieces takes one for each, so its pieces shade one another. */
    private int nextIndex;
    /** {@link #facesShaded} of each ship, for what was last uploaded. */
    private final Long2IntOpenHashMap facesByShip = new Long2IntOpenHashMap();

    public void delete() {
        if (headPtr != 0L) MemoryUtil.nmemFree(headPtr);
        headPtr = 0L;
        headBytes = 0;
        if (buffer != 0) GL15.glDeleteBuffers(buffer);
        if (texture != 0) GL11.glDeleteTextures(texture);
        buffer = texture = 0;
        bitsStart = bitsCapacity = 0;
        bits.clear();
        room.clear();
        uploadedHead.clear();
        casters.clear();
        uploaded.clear();
    }

    public void beginFrame() {
        casters.clear();
        nextIndex = 0;
        shipIndices.clear();
    }

    /** Adds one place a ship shows up in. {@code index}: {@link #indexForShip} of the ship, plus the image's own. */
    public void add(final long shipId, final int index, final ShipImage image, final VsShipVoxelCache.ShipVoxels voxels) {
        if (voxels.aoCount > 0) casters.add(new Caster(shipId, index, image, voxels));
    }

    /** This ship's index if it was given one this frame, else -1. Never assigns. A split ship's pieces follow on. */
    public int indexOfShip(final long shipId) {
        return shipIndices.getOrDefault(shipId, -1);
    }

    /** The first of {@code images} per-frame indices for a ship, one per place it shows up in, assigned on first use. */
    public int indexForShip(final long shipId, final int images) {
        final int existing = shipIndices.getOrDefault(shipId, -1);
        if (existing >= 0) return existing;
        final int assigned = nextIndex;
        nextIndex += images;
        shipIndices.put(shipId, assigned);
        return assigned;
    }

    /** Diagnostics: the ships that cast AO this frame. */
    public String describe() {
        final StringBuilder out = new StringBuilder();
        for (final Caster caster : casters) {
            out.append(String.format(java.util.Locale.ROOT, " #%d ship %d blocks %d at %.2f,%.2f,%.2f", caster.index,
                caster.shipId, caster.voxels.aoCount, caster.first.x, caster.first.y, caster.first.z));
        }
        return out.append(" ids=").append(shipIndices).toString();
    }

    /** How many ships, or pieces of split ones, cast AO. */
    public int size() {
        return casters.size();
    }

    /**
     * The sides of a ship that another ship's blocks could shade, a bit per face slot (VsVertexFlagPacker: down, up, north,
     * south, west, east in the ship's own axes); 0 when no ship is near enough to matter.
     *
     * <p>A block shades a face only from in front of its plane. A side whose planes all have every near ship behind them,
     * down to the plane of the ship's far edge, has nothing to shade it, and its vertices need not look: the outside of a
     * pile of ships is all such sides. Only full cubes' faces take ship AO, so the planes are whole blocks apart.
     */
    public int facesShaded(final ClientShip ship, final int shipIndex) {
        // While what is uploaded stays the same no ship in it has moved, this one included.
        boolean casts = false;
        for (int i = 0; i < casters.size() && !casts; i++) casts = casters.get(i).index == shipIndex;
        if (!casts) return findFacesShaded(ship, shipIndex);
        final int known = facesByShip.getOrDefault(ship.getId(), -1);
        if (known >= 0) return known;
        final int faces = findFacesShaded(ship, shipIndex);
        facesByShip.put(ship.getId(), faces);
        return faces;
    }

    private int findFacesShaded(final ClientShip ship, final int shipIndex) {
        final var box = ship.getRenderAABB();
        final AABBic blocks = ship.getShipAABB();
        if (box == null || blocks == null) return 63;
        final Matrix4dc m = ship.getRenderTransform().getShipToWorld();
        int faces = 0;
        for (int i = 0; i < casters.size() && faces != 63; i++) {
            final Caster other = casters.get(i);
            if (other.index == shipIndex) continue;
            final double reach = REACH * other.scale;
            if (other.min.x - reach > box.maxX() || other.max.x + reach < box.minX()
                || other.min.y - reach > box.maxY() || other.max.y + reach < box.minY()
                || other.min.z - reach > box.maxZ() || other.max.z + reach < box.minZ()) continue;
            final double cx = 0.5 * (other.min.x + other.max.x), hx = 0.5 * (other.max.x - other.min.x);
            final double cy = 0.5 * (other.min.y + other.max.y), hy = 0.5 * (other.max.y - other.min.y);
            final double cz = 0.5 * (other.min.z + other.max.z), hz = 0.5 * (other.max.z - other.min.z);
            // The other's extent along each ship axis, in ship coordinates. The columns are the axes times the scale, so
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

    /** The camera's position, for which ships to leave out when there are too many. */
    public void upload(final double cameraX, final double cameraY, final double cameraZ) {
        ensureGlObjects();
        fade(cameraX, cameraY, cameraZ);
        if (casters.isEmpty()) return;
        // Ships at rest: what is uploaded is still so.
        boolean same = !uploadedHead.isEmpty() && casters.size() == uploaded.size();
        for (int i = 0; same && i < casters.size(); i++) same = casters.get(i).same(uploaded.get(i));
        if (same) return;
        uploaded.clear();
        uploaded.addAll(casters);
        final boolean moved = placeBits();
        writeHead();
        if (head.size() > bitsStart * 4 || moved) {
            final int start = Math.max(bitsStart, head.size() > bitsStart * 4 ? head.size() / 4 * 3 / 2 + 64 : 0);
            if (!respecify(start, Math.max(bitsCapacity, room.end() + room.end() / 4))) return;
            // Where the bits are is in the records.
            writeHead();
        }
        if (head.equals(uploadedHead)) return;
        facesByShip.clear();
        uploadedHead.clear();
        uploadedHead.addAll(head);
        final int bytes = head.size() * 4;
        if (bytes > headBytes) {
            headBytes = bytes + bytes / 2;
            headPtr = MemoryUtil.nmemReallocChecked(headPtr, headBytes);
        }
        MemoryUtil.memIntBuffer(headPtr, head.size()).put(head.elements(), 0, head.size());
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER, 0L, bytes, headPtr);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
    }

    private void fade(final double x, final double y, final double z) {
        final VsShipBudget budget = new VsShipBudget(VsShipBudget.texels);
        for (final Caster caster : casters) budget.add(distance(caster, x, y, z), caster.voxels.aoTexels);
        budget.settle();
        for (final Caster caster : casters) caster.strength = budget.share(distance(caster, x, y, z));
        casters.removeIf(caster -> caster.strength <= 0.0f);
    }

    private static double distance(final Caster c, final double x, final double y, final double z) {
        return VsShipBudget.distance(x, y, z, c.min.x, c.min.y, c.min.z, c.max.x, c.max.y, c.max.z);
    }

    /** Gives every ship's bits a place and uploads those that changed. Returns whether they no longer fit the buffer. */
    private boolean placeBits() {
        for (final Bits place : bits.values()) place.used = false;
        for (final Caster caster : casters) {
            final Bits place = bits.get(caster.shipId);
            if (place != null) place.used = true;
        }
        bits.values().removeIf(place -> {
            if (!place.used) room.free(place.at);
            return !place.used;
        });
        for (final Caster caster : casters) {
            Bits place = bits.get(caster.shipId);
            if (place != null && place.version == caster.version) continue;
            if (place != null && place.texels != caster.voxels.aoTexels) {
                room.free(place.at);
                place = null;
            }
            if (place == null) {
                place = new Bits();
                place.texels = caster.voxels.aoTexels;
                place.at = room.allocate(place.texels);
                bits.put(caster.shipId, place);
            }
            place.version = caster.version;
            if (room.end() <= bitsCapacity) uploadBits(place, caster);
        }
        return room.end() > bitsCapacity;
    }

    private void uploadBits(final Bits place, final Caster caster) {
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER, (long) (bitsStart + place.at) * TEXEL, (long) place.texels * TEXEL,
            caster.voxels.aoPtr);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
    }

    /** Makes the buffer anew and uploads all bits. False when it is more than the driver takes: then no ship casts AO. */
    private boolean respecify(final int start, final int capacity) {
        final long texels = (long) start + capacity;
        if (texels > GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE) || texels * TEXEL > Integer.MAX_VALUE) {
            if (!full) LoggerFactory.getLogger("VS2").error("The ships' blocks take {} texels, more than the graphics driver "
                + "has room for in a buffer texture ({}); ships cast no ambient occlusion on one another or on the world",
                texels, GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE));
            full = true;
            casters.clear();
            return false;
        }
        full = false;
        bitsStart = start;
        bitsCapacity = capacity;
        uploadedHead.clear();
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GL15.nglBufferData(GL31.GL_TEXTURE_BUFFER, texels * TEXEL, MemoryUtil.NULL, GL15.GL_DYNAMIC_DRAW);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        // Some drivers look the store up when the texture is made, so it is tied to the new one.
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
        GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, buffer);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        for (final Caster caster : casters) uploadBits(bits.get(caster.shipId), caster);
        return true;
    }

    private void writeHead() {
        final int records = 2, cells = records + casters.size() * RECORD_TEXELS;
        final int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, size = new int[3];
        final double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (final Caster caster : casters) {
            final double reach = REACH * caster.scale;
            for (int axis = 0; axis < 3; axis++) {
                low[axis] = Math.min(low[axis], (int) Math.floor(caster.min.get(axis) - reach));
                high[axis] = Math.max(high[axis], caster.max.get(axis) + reach);
            }
        }
        double cell = SMALLEST_CELL;
        long count;
        while (true) {
            count = 1L;
            for (int axis = 0; axis < 3; axis++) {
                size[axis] = (int) Math.floor((high[axis] - low[axis]) / cell) + 1;
                count *= size[axis];
            }
            if (count <= MOST_CELLS) break;
            cell *= 1.25;
        }

        // Which ships each cell has: their records, one ship after the other, then sorted by cell.
        final int[] counts = new int[(int) count + 1];
        pairs.clear();
        final Vector3d scratch = new Vector3d();
        for (int i = 0; i < casters.size(); i++) {
            final Caster caster = casters.get(i);
            final double reach = REACH * caster.scale;
            // From anywhere in the cell, not just from its middle; and a little for rounding.
            final double most = REACH + 0.01 + 0.5 * Math.sqrt(3.0) * cell / caster.scale;
            final int[] from = new int[3], to = new int[3];
            for (int axis = 0; axis < 3; axis++) {
                from[axis] = Math.max(0, (int) Math.floor((caster.min.get(axis) - reach - low[axis] - 0.01) / cell));
                to[axis] = Math.min(size[axis] - 1, (int) Math.floor((caster.max.get(axis) + reach - low[axis] + 0.01) / cell));
            }
            // A cell's middle on the ship's grid, from the first one on by a step a cell.
            caster.turn.transformInverse(scratch.set(low[0] + (from[0] + 0.5) * cell, low[1] + 0.5 * cell, low[2] + 0.5 * cell)
                .sub(caster.first)).div(caster.scale);
            final double bx = scratch.x, by = scratch.y, bz = scratch.z;
            caster.turn.transformInverse(scratch.set(cell, 0.0, 0.0)).div(caster.scale);
            final double xx = scratch.x, xy = scratch.y, xz = scratch.z;
            caster.turn.transformInverse(scratch.set(0.0, cell, 0.0)).div(caster.scale);
            final double yx = scratch.x, yy = scratch.y, yz = scratch.z;
            caster.turn.transformInverse(scratch.set(0.0, 0.0, cell)).div(caster.scale);
            final double zx = scratch.x, zy = scratch.y, zz = scratch.z;
            for (int z = from[2]; z <= to[2]; z++) {
                for (int y = from[1]; y <= to[1]; y++) {
                    double px = bx + y * yx + z * zx, py = by + y * yy + z * zy, pz = bz + y * yz + z * zz;
                    for (int x = from[0]; x <= to[0]; x++, px += xx, py += xy, pz += xz) {
                        final double dx = Math.max(Math.max(-px, px - (caster.voxels.sizeX() - 1)), 0.0);
                        final double dy = Math.max(Math.max(-py, py - (caster.voxels.sizeY() - 1)), 0.0);
                        final double dz = Math.max(Math.max(-pz, pz - (caster.voxels.sizeZ() - 1)), 0.0);
                        if (dx * dx + dy * dy + dz * dz > most * most) continue;
                        final int at = x + size[0] * (y + size[1] * z);
                        counts[at]++;
                        pairs.add(at);
                        pairs.add(records + i * RECORD_TEXELS);
                    }
                }
            }
        }
        final int list = cells + ((int) count + 1) / 2, listed = pairs.size() / 2;
        int cuts = list + (listed + 3) / 4;

        head.clear();
        head.size((cuts) * 4);
        final int[] out = head.elements();
        java.util.Arrays.fill(out, 0, cuts * 4, 0);
        for (int axis = 0; axis < 3; axis++) {
            out[axis] = low[axis];
            out[4 + axis] = size[axis];
        }
        out[3] = Float.floatToRawIntBits((float) (1.0 / cell));
        out[7] = cells;
        next.clear();
        int first = list * 4;
        for (int c = 0; c < count; c++) {
            out[(cells + (c >> 1)) * 4 + (c & 1) * 2] = first;
            out[(cells + (c >> 1)) * 4 + (c & 1) * 2 + 1] = counts[c];
            next.add(first);
            first += counts[c];
        }
        for (int k = 0; k < pairs.size(); k += 2) {
            final int at = pairs.getInt(k);
            out[next.getInt(at)] = pairs.getInt(k + 1);
            next.set(at, next.getInt(at) + 1);
        }
        for (int i = 0; i < casters.size(); i++) {
            final Caster caster = casters.get(i);
            // Appending may move the array that out is.
            final int at = (records + i * RECORD_TEXELS) * 4;
            final int x = (int) Math.floor(caster.first.x), y = (int) Math.floor(caster.first.y), z = (int) Math.floor(caster.first.z);
            putFloat(at, caster.turn.x);
            putFloat(at + 1, caster.turn.y);
            putFloat(at + 2, caster.turn.z);
            putFloat(at + 3, caster.turn.w);
            head.set(at + 4, x);
            head.set(at + 5, y);
            head.set(at + 6, z);
            head.set(at + 7, caster.index | Math.round(caster.strength * 255.0f) << 24);
            putFloat(at + 8, caster.first.x - x);
            putFloat(at + 9, caster.first.y - y);
            putFloat(at + 10, caster.first.z - z);
            putFloat(at + 11, 1.0 / caster.scale);
            head.set(at + 12, caster.voxels.sizeX() | caster.voxels.sizeY() << 16);
            head.set(at + 13, caster.voxels.sizeZ() | caster.cuts.size() << 16);
            head.set(at + 14, bitsStart + bits.get(caster.shipId).at);
            head.set(at + 15, cuts);
            for (final Vector4dc plane : caster.cuts) {
                // A block's centre is at the first one's plus the turned and scaled block.
                final Vector3d normal = caster.turn.transformInverse(new Vector3d(plane.x(), plane.y(), plane.z())).mul(caster.scale);
                final double from = plane.x() * caster.first.x + plane.y() * caster.first.y + plane.z() * caster.first.z + plane.w();
                head.size((++cuts) * 4);
                putFloat(cuts * 4 - 4, normal.x);
                putFloat(cuts * 4 - 3, normal.y);
                putFloat(cuts * 4 - 2, normal.z);
                putFloat(cuts * 4 - 1, from);
            }
        }
    }

    private void putFloat(final int at, final double value) {
        head.set(at, Float.floatToRawIntBits((float) value));
    }

    public void bind(final int textureUnit) {
        ensureGlObjects();
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + textureUnit);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
    }

    private void ensureGlObjects() {
        if (buffer != 0) return;
        buffer = GL15.glGenBuffers();
        texture = GL11.glGenTextures();
        // A name is no buffer yet until it has been bound, and glTexBuffer takes none that is not.
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GL15.nglBufferData(GL31.GL_TEXTURE_BUFFER, TEXEL, MemoryUtil.NULL, GL15.GL_DYNAMIC_DRAW);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
        GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, buffer);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
    }
}
