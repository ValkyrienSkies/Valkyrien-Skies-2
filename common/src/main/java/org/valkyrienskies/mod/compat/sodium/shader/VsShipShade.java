package org.valkyrienskies.mod.compat.sodium.shader;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.primitives.AABBdc;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.mod.common.render.ShipImage;

/**
 * Every ship's own light, in two boxes around it on its own block grid, by vanilla's rules and as if it were alone in the
 * world: the sky light it takes away, and the light its lamps give. The chunk shaders look surfaces up in them
 * (include/vs_ship_shade.glsl), so a ship's shadow and lamplight move and turn with it exactly, instead of being worked
 * out anew on the world's grid.
 *
 * <p>The shade depends on the ship's blocks and on which way is up for them, the lamplight on the blocks alone, and each is
 * only redone when that changes: a ship that moves or turns level costs its transform. The boxes lie behind the flood's
 * sections in the same buffer, a record per ship first (RECORD_INTS), so that the shaders need nothing more bound; each
 * section lists the ships that can matter in it.
 *
 * <p>Ships cut by a portal and ones past the size limits go without. Where they are the world's flood has the say.
 */
final class VsShipShade {
    /** Ships a section lists; VSF_SHIPS_PER_SECTION in the shaders. */
    static final int SHIPS_PER_SECTION = 12;
    /** A section's list when the flood has the say in it: more ships than it lists, or one without boxes. */
    private static final int BY_FLOOD = -1;
    private static final int RECORD_INTS = 16;
    private static final int MAX_SHIPS = 512;
    private static final int MAX_CELLS = 1 << 21;
    private static final int MAX_CELLS_IN_ALL = 1 << 23;
    /** The shaders have nine bits for it. */
    private static final int MAX_SIZE = 500;
    // Flags in a record's second word; VSF_BOX_* in the shaders.
    private static final int HAS_SHADE = 1 << 29, LAMPS = 1 << 30, SHADE = 1 << 31;
    /** How far light goes from full to none. */
    private static final int SPREADS = 14;
    private static final int TILE = VsComputeProgram.LOCAL_SIZE;
    /** VsShade in vs_shade_common.glsl. */
    private static final long SHADE_BYTES = 96L;
    /** Lines per cell the edge of a tilted ship runs through, and how many when there is much to do at once. */
    private static final int RAYS = 64, FEW_RAYS = 24;
    private static final int MANY_CELLS = 1 << 17;
    private static final int LAMP_HULL = 0x80000000;

    private static final class Box {
        long shipId;
        int shipIndex;
        VsShipVoxelCache.ShipVoxels voxels;
        long facesPtr;
        int revision, sizeX, sizeY, sizeZ;
        /** How much wider the lamps' box is than the ship: how far their light goes. 0 without lamps. */
        int reach;
        boolean shades;
        /** Nothing of the world and no other ship within reach of its light. */
        boolean alone;
        final Matrix4d toBox = new Matrix4d();
        double minX, minY, minZ, maxX, maxY, maxZ;
        final Vector3d up = new Vector3d(), builtUp = new Vector3d();
        /** The shadow's map: its directions in the ship's axes, its size, and the axis up is nearest to. See vs_shade_flat.comp. */
        final Vector3d flatX = new Vector3d(), flatY = new Vector3d();
        int flatWidth, flatHeight, nearestAxis, flatRoom;
        int shadeData, flatData, lampData;
        boolean built;

        int cells(final int margin) {
            return (sizeX + 2 * margin) * (sizeY + 2 * margin) * (sizeZ + 2 * margin);
        }

        int words(final int margin) {
            return ((sizeX + 2 * margin + 1) * (sizeY + 2 * margin + 1) * (sizeZ + 2 * margin + 1) + 3) / 4;
        }

        int flatWords() {
            return ((flatWidth + 1) * (flatHeight + 1) + 3) / 4;
        }

        /** Lays two of the ship's axes level, for the shadow's map to go along. vsf_mapShade has the same. */
        void layFlat() {
            final double ax = Math.abs(up.x), ay = Math.abs(up.y), az = Math.abs(up.z);
            nearestAxis = ax > ay && ax > az ? 0 : ay >= az ? 1 : 2;
            final int first = (nearestAxis + 1) % 3, second = (nearestAxis + 2) % 3;
            final Vector3d a = new Vector3d(up).mul(-up.get(first)), b = new Vector3d(up).mul(-up.get(second));
            a.setComponent(first, a.get(first) + 1.0).normalize();
            b.setComponent(second, b.get(second) + 1.0).normalize();
            final Vector3d sum = new Vector3d(a).add(b).normalize(), diff = new Vector3d(a).sub(b).normalize();
            flatX.set(sum).add(diff).mul(Math.sqrt(0.5));
            flatY.set(sum).sub(diff).mul(Math.sqrt(0.5));
            // As wide as the box from below, by whole cells on both sides of a level ship's own.
            flatWidth = wide(flatX, first);
            flatHeight = wide(flatY, second);
        }

        private int wide(final Vector3d along, final int axis) {
            final int[] size = {sizeX + 2, sizeY + 2, sizeZ + 2};
            final double half = 0.5 * (Math.abs(along.x) * size[0] + Math.abs(along.y) * size[1] + Math.abs(along.z) * size[2]);
            return size[axis] + 2 * (int) Math.ceil(Math.max(0.0, half - 0.5 * size[axis] - 1.0e-6));
        }

        boolean sameShape(final Box o) {
            return shipId == o.shipId && voxels == o.voxels && facesPtr == o.facesPtr && revision == o.revision
                && sizeX == o.sizeX && sizeY == o.sizeY && sizeZ == o.sizeZ && reach == o.reach && shades == o.shades;
        }
    }

    private List<Box> boxes = new ArrayList<>(), before = new ArrayList<>();
    private final List<AABBdc> without = new ArrayList<>();
    private int cellsInAll;
    private int builtInto = -1;
    private boolean warned;

    private VsComputeProgram direct, spread, corners, flat, lampSpread, lampCorners;
    private int shadesBuffer, tilesBuffer, blocksBuffer, lightA, lightB;
    private long lightBytes;

    void begin() {
        final List<Box> swap = before;
        before = boxes;
        boxes = swap;
        boxes.clear();
        without.clear();
        cellsInAll = 0;
    }

    /** {@code shades}: whether ships block the world's sky light at all. {@code shipIndex}: as the shaders know the ship being drawn. */
    void add(final long shipId, final int shipIndex, final ShipImage image, final VsShipVoxelCache.ShipVoxels voxels,
        final int revision, final boolean shades) {
        final int reach = voxels.exitCount() == 0 ? 0 : Math.min(voxels.maxExitLevel(), 15);
        if (!shades && reach == 0) return;
        final int most = Math.max(voxels.sizeX, Math.max(voxels.sizeY, voxels.sizeZ));
        final long cells = most > MAX_SIZE ? Long.MAX_VALUE / 2 : (long) (voxels.sizeX + 2 * Math.max(reach, 1))
            * (voxels.sizeY + 2 * Math.max(reach, 1)) * (voxels.sizeZ + 2 * Math.max(reach, 1));
        final boolean tooLarge = cells > MAX_CELLS || cellsInAll + cells > MAX_CELLS_IN_ALL || boxes.size() >= MAX_SHIPS;
        if (tooLarge && !warned) {
            warned = true;
            LoggerFactory.getLogger("VS2").info("Some ships are too large, or too many, for their light to be worked out on "
                + "their own grid; the world's is used around them");
        }
        if (image.isCut() || tooLarge || voxels.facesPtr == 0L) {
            without.add(image.bounds());
            return;
        }
        final Box box = new Box();
        box.shipId = shipId;
        box.shipIndex = shipIndex;
        box.voxels = voxels;
        box.facesPtr = voxels.facesPtr;
        box.revision = revision;
        box.sizeX = voxels.sizeX;
        box.sizeY = voxels.sizeY;
        box.sizeZ = voxels.sizeZ;
        box.reach = reach;
        box.shades = shades;
        final Matrix4dc shipToWorld = image.shipToWorld();
        final Matrix4d toWorld = new Matrix4d(shipToWorld)
            .translate(voxels.minX() - 1.0, voxels.minY() - 1.0, voxels.minZ() - 1.0);
        toWorld.invertAffine(box.toBox);
        box.toBox.transformDirection(box.up.set(0.0, 1.0, 0.0)).normalize();
        box.layFlat();
        final Vector3d min = new Vector3d(), max = new Vector3d();
        toWorld.transformAab(0.0, 0.0, 0.0, box.sizeX + 2.0, box.sizeY + 2.0, box.sizeZ + 2.0, min, max);
        box.minX = min.x;
        box.minY = min.y;
        box.minZ = min.z;
        box.maxX = max.x;
        box.maxY = max.y;
        box.maxZ = max.z;
        cellsInAll += (int) cells;
        boxes.add(box);
    }

    /** What {@link #update} writes that does not follow from where the ships are and what they are made of. */
    long state() {
        long state = boxes.size();
        for (final Box box : boxes) {
            state = (state * 31L + box.shipIndex) * 31L + (box.alone ? 1 : 0) + (box.shades ? 2 : 0) + 4L * box.revision;
        }
        return state;
    }

    /** Settles where each box goes. Returns the ints the boxes take behind the sections. */
    int layOut() {
        boolean same = boxes.size() == before.size();
        for (int i = 0; same && i < boxes.size(); i++) {
            // The map grows and shrinks as the ship tilts; it gets some room, so that what lies behind it need not move each time.
            final Box box = boxes.get(i), last = before.get(i);
            same = box.sameShape(last) && box.flatWords() <= last.flatRoom;
            box.flatRoom = last.flatRoom;
        }
        if (!same) for (final Box box : boxes) box.flatRoom = box.flatWords() + box.flatWords() / 4 + 16;
        int at = boxes.size() * RECORD_INTS;
        for (int i = 0; i < boxes.size(); i++) {
            final Box box = boxes.get(i);
            box.shadeData = at;
            if (box.shades) at += box.words(1);
            box.lampData = at;
            if (box.reach > 0) at += 2 * box.words(box.reach);
            // Last, since its size changes.
            box.flatData = at;
            if (box.shades) at += box.flatRoom;
            if (same) {
                box.built = before.get(i).built;
                box.builtUp.set(before.get(i).builtUp);
            }
        }
        return at;
    }

    /** Appends the sections each ship's light and shadow reach around it, as {@link #addColumns} does those below. */
    void addReach(final IntArrayList to) {
        for (final Box box : boxes) {
            final double far = box.reach + 2.5;
            to.add((int) Math.floor(box.minX - far) >> 4);
            to.add((int) Math.floor(box.minY - far) >> 4);
            to.add((int) Math.floor(box.minZ - far) >> 4);
            to.add((int) Math.floor(box.maxX + far) >> 4);
            to.add((int) Math.floor(box.maxY + far) >> 4);
            to.add((int) Math.floor(box.maxZ + far) >> 4);
        }
    }

    /** As far as light goes, and a little. */
    private static final double NEAR = 17.0;

    /** Finds the ships that are alone: no other within reach, and all of the world's blocks further below. */
    void findAlone(final net.minecraft.client.multiplayer.ClientLevel level) {
        // The ground is looked at once a second.
        if (level.getGameTime() - groundAt >= 20L || level.getGameTime() < groundAt) {
            groundAt = level.getGameTime();
            ground.clear();
        }
        for (int i = 0; i < boxes.size(); i++) {
            final Box box = boxes.get(i);
            box.alone = without.isEmpty();
            for (int k = 0; k < boxes.size() && box.alone; k++) {
                final Box other = boxes.get(k);
                // A ship far above shades it too.
                box.alone = k == i || other.minX - NEAR > box.maxX || other.maxX + NEAR < box.minX || other.minZ - NEAR > box.maxZ
                    || other.maxZ + NEAR < box.minZ || other.maxY + NEAR < box.minY;
            }
            for (int z = (int) Math.floor(box.minZ - NEAR) >> 4; z <= (int) Math.floor(box.maxZ + NEAR) >> 4 && box.alone; z++) {
                for (int x = (int) Math.floor(box.minX - NEAR) >> 4; x <= (int) Math.floor(box.maxX + NEAR) >> 4 && box.alone; x++) {
                    final long chunk = net.minecraft.world.level.ChunkPos.asLong(x, z);
                    if (!ground.containsKey(chunk)) ground.put(chunk, highest(level, x, z));
                    box.alone = ground.get(chunk) + NEAR <= box.minY;
                }
            }
        }
    }

    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap ground = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private long groundAt = Long.MIN_VALUE / 2;

    private static int highest(final net.minecraft.client.multiplayer.ClientLevel level, final int x, final int z) {
        final var heights = level.getChunk(x, z).getOrCreateHeightmapUnprimed(
            net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE);
        int highest = level.getMinBuildHeight();
        for (int i = 0; i < 256; i++) highest = Math.max(highest, heights.getFirstAvailable(i & 15, i >> 4));
        return highest;
    }

    /**
     * Appends the sections straight under each ship, six ints per box, from the ones the flood covers down to the ground: a
     * ship's shadow falls however far, and the shaders find its ship through the section.
     */
    void addColumns(final net.minecraft.client.multiplayer.ClientLevel level, final IntArrayList columns) {
        for (final Box box : boxes) {
            if (!box.shades) continue;
            final int x0 = (int) Math.floor(box.minX - 2.5) >> 4, x1 = (int) Math.floor(box.maxX + 2.5) >> 4,
                z0 = (int) Math.floor(box.minZ - 2.5) >> 4, z1 = (int) Math.floor(box.maxZ + 2.5) >> 4;
            final int top = (int) Math.floor(box.minY) >> 4;
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    int ground = Integer.MAX_VALUE;
                    for (int i = 0; i < 16; i++) {
                        ground = Math.min(ground, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                            (x << 4) + (i & 3) * 5, (z << 4) + (i >> 2) * 5));
                    }
                    // A section more, for what lies lower between those points.
                    final int bottom = Math.max(level.getMinSection(), (ground >> 4) - 1);
                    if (bottom > top) continue;
                    columns.add(x);
                    columns.add(bottom);
                    columns.add(z);
                    columns.add(x);
                    columns.add(top);
                    columns.add(z);
                }
            }
        }
    }

    /**
     * Appends, for each active section, the records of the ships that can matter in it, SHIPS_PER_SECTION each, 0 for none.
     *
     * @param flooded whether there is a flood to leave the crowded ones to
     */
    void listBySection(final IntArrayList slotPositions, final int sections, final int tail, final boolean flooded) {
        // Where each section is among them; they are mostly the last frame's.
        boolean same = sections * 4 == known.size();
        for (int i = 0; same && i < known.size(); i++) same = known.getInt(i) == slotPositions.getInt(i);
        if (!same) {
            known.clear();
            known.addElements(0, slotPositions.elements(), 0, sections * 4);
            sectionAt.clear();
            sectionAt.defaultReturnValue(-1);
            lowest = Integer.MAX_VALUE;
            for (int i = 0; i < sections; i++) {
                final int y = known.getInt(i * 4 + 2);
                lowest = Math.min(lowest, y);
                sectionAt.put(net.minecraft.core.SectionPos.asLong(known.getInt(i * 4 + 1), y, known.getInt(i * 4 + 3)), i);
            }
        }
        final int start = slotPositions.size();
        slotPositions.size(start + sections * SHIPS_PER_SECTION);
        final int[] lists = slotPositions.elements();
        java.util.Arrays.fill(lists, start, start + sections * SHIPS_PER_SECTION, 0);
        // A triangle's corners look 1.5 blocks past themselves, half a block out of its face.
        final double margin = 2.5;
        // From the lowest up, so that where there are too many it is those far above that are left out: what is under them mostly
        // has a nearer one's shade.
        order.clear();
        for (int i = 0; i < boxes.size(); i++) order.add(i);
        order.sort((a, b) -> Double.compare(boxes.get(a).minY, boxes.get(b).minY));
        for (int n = 0; n < order.size(); n++) {
            final int i = order.getInt(n);
            final Box box = boxes.get(i);
            final int record = tail + i * RECORD_INTS;
            // Its shadow goes straight down, however far; its light as far all around as it reaches.
            final int top = (int) Math.floor(box.maxY + margin) >> 4;
            if (box.shades) list(lists, start, record, flooded, box, margin, lowest, top);
            if (box.reach > 0) {
                final double far = box.reach + margin;
                list(lists, start, record, flooded, box, far, (int) Math.floor(box.minY - far) >> 4, (int) Math.floor(box.maxY + far) >> 4);
            }
        }
        if (!flooded) return;
        for (final AABBdc ship : without) {
            if (ship == null) continue;
            final double far = 15.0 + margin;
            for (int y = lowest; y <= (int) Math.floor(ship.maxY() + far) >> 4; y++) {
                for (int z = (int) Math.floor(ship.minZ() - far) >> 4; z <= (int) Math.floor(ship.maxZ() + far) >> 4; z++) {
                    for (int x = (int) Math.floor(ship.minX() - far) >> 4; x <= (int) Math.floor(ship.maxX() + far) >> 4; x++) {
                        final int section = sectionAt.get(net.minecraft.core.SectionPos.asLong(x, y, z));
                        if (section >= 0) leaveToFlood(lists, start + section * SHIPS_PER_SECTION);
                    }
                }
            }
        }
    }

    private final IntArrayList known = new IntArrayList(), order = new IntArrayList();
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap sectionAt = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private int lowest;

    private void list(final int[] lists, final int start, final int record, final boolean flooded, final Box box, final double far,
        final int bottom, final int top) {
        for (int y = Math.max(bottom, lowest); y <= top; y++) {
            for (int z = (int) Math.floor(box.minZ - far) >> 4; z <= (int) Math.floor(box.maxZ + far) >> 4; z++) {
                for (int x = (int) Math.floor(box.minX - far) >> 4; x <= (int) Math.floor(box.maxX + far) >> 4; x++) {
                    final int section = sectionAt.get(net.minecraft.core.SectionPos.asLong(x, y, z));
                    if (section < 0) continue;
                    final int first = start + section * SHIPS_PER_SECTION;
                    int k = 0;
                    while (k < SHIPS_PER_SECTION && lists[first + k] != 0 && lists[first + k] != record && lists[first + k] != BY_FLOOD) k++;
                    if (k == SHIPS_PER_SECTION) {
                        if (flooded) leaveToFlood(lists, first);
                    } else if (lists[first + k] == 0) {
                        lists[first + k] = record;
                    }
                }
            }
        }
    }

    private static void leaveToFlood(final int[] lists, final int first) {
        java.util.Arrays.fill(lists, first, first + SHIPS_PER_SECTION, 0);
        lists[first] = BY_FLOOD;
    }

    /**
     * Writes the records and redoes the boxes that need it. Uses the shader storage bindings 0 to 5.
     *
     * @param sections the buffer with the flood's sections, {@code tail} the int in it the boxes start at, and
     *     {@code generation} a number that changes whenever the buffer loses its contents
     */
    void update(final int sections, final int tail, final int generation) {
        if (boxes.isEmpty()) return;
        if (generation != builtInto) {
            builtInto = generation;
            for (final Box box : boxes) box.built = false;
        }
        final int recordBytes = boxes.size() * RECORD_INTS * 4;
        final long records = MemoryUtil.nmemAllocChecked(recordBytes);
        try {
            for (int i = 0; i < boxes.size(); i++) writeRecord(boxes.get(i), records + (long) i * RECORD_INTS * 4, tail);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, sections);
            GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER, (long) tail * 4, recordBytes, records);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        } finally {
            MemoryUtil.nmemFree(records);
        }

        final List<Box> shade = new ArrayList<>(), lamps = new ArrayList<>();
        for (final Box box : boxes) {
            if (box.reach > 0 && !box.built) lamps.add(box);
            if (box.shades && (!box.built || box.up.distanceSquared(box.builtUp) >= 1.0e-10)) {
                shade.add(box);
                box.builtUp.set(box.up);
            }
            box.built = true;
        }
        if (shade.isEmpty() && lamps.isEmpty()) return;
        if (direct == null) {
            direct = VsComputeProgram.load("vs_shade_direct.comp");
            spread = VsComputeProgram.load("vs_shade_spread.comp");
            corners = VsComputeProgram.load("vs_shade_corners.comp");
            flat = VsComputeProgram.load("vs_shade_flat.comp");
            lampSpread = VsComputeProgram.load("vs_lamp_spread.comp");
            lampCorners = VsComputeProgram.load("vs_lamp_corners.comp");
        }
        if (!shade.isEmpty()) build(shade, false, sections, tail);
        if (!lamps.isEmpty()) build(lamps, true, sections, tail);
    }

    private static void writeRecord(final Box box, final long at, final int tail) {
        // Positions are taken from the block the box's own corner is in: the same small numbers wherever the ship is.
        final Vector3d corner = new Matrix4d(box.toBox).invertAffine().transformPosition(new Vector3d());
        final int ox = (int) Math.floor(corner.x), oy = (int) Math.floor(corner.y), oz = (int) Math.floor(corner.z);
        final Vector3d move = box.toBox.transformPosition(new Vector3d(ox, oy, oz));
        final Quaterniond turn = box.toBox.getNormalizedRotation(new Quaterniond());
        MemoryUtil.memPutFloat(at, (float) turn.x);
        MemoryUtil.memPutFloat(at + 4, (float) turn.y);
        MemoryUtil.memPutFloat(at + 8, (float) turn.z);
        MemoryUtil.memPutFloat(at + 12, (float) turn.w);
        MemoryUtil.memPutFloat(at + 16, (float) move.x);
        MemoryUtil.memPutFloat(at + 20, (float) move.y);
        MemoryUtil.memPutFloat(at + 24, (float) move.z);
        MemoryUtil.memPutFloat(at + 28, (float) box.toBox.getScale(new Vector3d()).x);
        MemoryUtil.memPutInt(at + 32, (box.sizeX + 2) | (box.sizeY + 2) << 9 | (box.sizeZ + 2) << 18 | box.reach << 27);
        MemoryUtil.memPutInt(at + 36, tail + box.shadeData | (box.shades ? SHADE | HAS_SHADE : 0) | (box.reach > 0 ? LAMPS : 0));
        MemoryUtil.memPutInt(at + 40, ox);
        MemoryUtil.memPutInt(at + 44, oy);
        MemoryUtil.memPutInt(at + 48, oz);
        MemoryUtil.memPutInt(at + 52, box.shipIndex);
        MemoryUtil.memPutInt(at + 56, box.flatWidth | box.flatHeight << 10 | box.nearestAxis << 20);
        MemoryUtil.memPutInt(at + 60, box.alone ? 1 : 0);
    }

    /** Works these ships' shade out, or with {@code lamps} their lamplight. */
    private void build(final List<Box> ships, final boolean lamps, final int sections, final int tail) {
        int blockInts = 0, cells = 0, cellTiles = 0, wordTiles = 0, flatTiles = 0, flatWordTiles = 0;
        for (final Box box : ships) {
            final int margin = lamps ? box.reach : 1;
            blockInts += (box.sizeX * box.sizeY * box.sizeZ + 3) / 4;
            cells += box.cells(margin);
            cellTiles += (box.cells(margin) + TILE - 1) / TILE;
            wordTiles += (box.words(margin) + TILE - 1) / TILE;
            if (lamps) continue;
            // The maps' cells come behind the boxes' in the same buffers.
            cells += box.flatWidth * box.flatHeight;
            flatTiles += (box.flatWidth * box.flatHeight + TILE - 1) / TILE;
            flatWordTiles += (box.flatWords() + TILE - 1) / TILE;
        }
        final long shades = MemoryUtil.nmemAllocChecked(ships.size() * SHADE_BYTES);
        final long tiles = MemoryUtil.nmemAllocChecked((cellTiles + wordTiles + flatTiles + flatWordTiles) * 8L);
        final long blocks = MemoryUtil.nmemAllocChecked(blockInts * 4L);
        final long start = lamps ? MemoryUtil.nmemCallocChecked(cells, 4L) : MemoryUtil.NULL;
        try {
            int blocksAt = 0, cellAt = 0;
            long tile = tiles, wordTile = tiles + cellTiles * 8L, flatTile = wordTile + wordTiles * 8L,
                flatWordTile = flatTile + flatTiles * 8L;
            for (int i = 0; i < ships.size(); i++) {
                final Box box = ships.get(i);
                final int margin = lamps ? box.reach : 1;
                final long at = shades + i * SHADE_BYTES;
                MemoryUtil.memPutInt(at, box.sizeX + 2 * margin);
                MemoryUtil.memPutInt(at + 4, box.sizeY + 2 * margin);
                MemoryUtil.memPutInt(at + 8, box.sizeZ + 2 * margin);
                MemoryUtil.memPutInt(at + 12, blocksAt);
                MemoryUtil.memPutInt(at + 16, cellAt);
                MemoryUtil.memPutInt(at + 20, tail + (lamps ? box.lampData : box.shadeData));
                MemoryUtil.memPutInt(at + 24, margin);
                MemoryUtil.memPutInt(at + 28, 0);
                MemoryUtil.memPutFloat(at + 32, (float) box.up.x);
                MemoryUtil.memPutFloat(at + 36, (float) box.up.y);
                MemoryUtil.memPutFloat(at + 40, (float) box.up.z);
                MemoryUtil.memPutFloat(at + 44, 0.0f);
                MemoryUtil.memPutInt(at + 48, box.flatWidth);
                MemoryUtil.memPutInt(at + 52, box.flatHeight);
                MemoryUtil.memPutInt(at + 56, cellAt + box.cells(margin));
                MemoryUtil.memPutInt(at + 60, tail + box.flatData);
                putVector(at + 64, box.flatX);
                putVector(at + 80, box.flatY);
                final int count = box.sizeX * box.sizeY * box.sizeZ;
                MemoryUtil.memCopy(box.facesPtr, blocks + blocksAt * 4L, count);
                if (lamps) startLamps(box, start + cellAt * 4L);
                blocksAt += (count + 3) / 4;
                cellAt += box.cells(margin);
                for (int c = 0; c < box.cells(margin); c += TILE, tile += 8) {
                    MemoryUtil.memPutInt(tile, i);
                    MemoryUtil.memPutInt(tile + 4, c);
                }
                for (int w = 0; w < box.words(margin); w += TILE, wordTile += 8) {
                    MemoryUtil.memPutInt(wordTile, i);
                    MemoryUtil.memPutInt(wordTile + 4, w);
                }
                if (lamps) continue;
                cellAt += box.flatWidth * box.flatHeight;
                for (int c = 0; c < box.flatWidth * box.flatHeight; c += TILE, flatTile += 8) {
                    MemoryUtil.memPutInt(flatTile, i);
                    MemoryUtil.memPutInt(flatTile + 4, c);
                }
                for (int w = 0; w < box.flatWords(); w += TILE, flatWordTile += 8) {
                    MemoryUtil.memPutInt(flatWordTile, i);
                    MemoryUtil.memPutInt(flatWordTile + 4, w);
                }
            }
            shadesBuffer = upload(shadesBuffer, ships.size() * SHADE_BYTES, shades);
            blocksBuffer = upload(blocksBuffer, blockInts * 4L, blocks);
            tilesBuffer = upload(tilesBuffer, cellTiles * 8L, tiles);
            if (cells * 4L > lightBytes) {
                lightBytes = cells * 5L;
                lightA = upload(lightA, lightBytes, MemoryUtil.NULL);
                lightB = upload(lightB, lightBytes, MemoryUtil.NULL);
            }
            if (lamps) {
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, lightA);
                GL15.nglBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, cells * 4L, start);
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            }
            bind(0, shadesBuffer);
            bind(1, tilesBuffer);
            bind(2, blocksBuffer);
            bind(3, lightA);
            bind(4, lightB);
            bind(5, sections);
            final int rays = cells > MANY_CELLS ? FEW_RAYS : RAYS;
            if (!lamps) {
                direct.bind();
                direct.set("u_Rays", rays);
                GL43.glDispatchCompute(cellTiles, 1, 1);
                GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            }
            (lamps ? lampSpread : spread).bind();
            spread(cellTiles);
            tilesBuffer = upload(tilesBuffer, wordTiles * 8L, tiles + cellTiles * 8L);
            bind(1, tilesBuffer);
            (lamps ? lampCorners : corners).bind();
            GL43.glDispatchCompute(wordTiles, 1, 1);
            if (!lamps) {
                tilesBuffer = upload(tilesBuffer, flatTiles * 8L, tiles + (cellTiles + wordTiles) * 8L);
                bind(1, tilesBuffer);
                flat.bind();
                flat.set("u_Rays", rays);
                flat.set("u_Step", 0);
                GL43.glDispatchCompute(flatTiles, 1, 1);
                GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                flat.set("u_Step", 1);
                spread(flatTiles);
                tilesBuffer = upload(tilesBuffer, flatWordTiles * 8L, tiles + (cellTiles + wordTiles + flatTiles) * 8L);
                bind(1, tilesBuffer);
                flat.set("u_Step", 2);
                GL43.glDispatchCompute(flatWordTiles, 1, 1);
            }
            // The buffers above are used again, from here, for the other kind.
            GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        } finally {
            MemoryUtil.nmemFree(shades);
            MemoryUtil.nmemFree(tiles);
            MemoryUtil.nmemFree(blocks);
            if (start != MemoryUtil.NULL) MemoryUtil.nmemFree(start);
        }
    }

    /** Runs the bound program once for every block light goes, between the two light buffers. It ends up in the first. */
    private void spread(final int tiles) {
        for (int i = 0; i < SPREADS; i++) {
            bind(3, i % 2 == 0 ? lightA : lightB);
            bind(4, i % 2 == 0 ? lightB : lightA);
            GL43.glDispatchCompute(tiles, 1, 1);
            GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        }
        // An even number of steps: the last one wrote the first buffer.
        bind(3, lightA);
        bind(4, lightB);
    }

    private static void putVector(final long at, final Vector3d v) {
        MemoryUtil.memPutFloat(at, (float) v.x);
        MemoryUtil.memPutFloat(at + 4, (float) v.y);
        MemoryUtil.memPutFloat(at + 8, (float) v.z);
        MemoryUtil.memPutFloat(at + 12, 0.0f);
    }

    /** What the lamps' box starts from: hull, and the ship's light in the cells it comes out of the hull in. */
    private static void startLamps(final Box box, final long cells) {
        final int width = box.sizeX + 2 * box.reach, depth = box.sizeZ + 2 * box.reach;
        int block = 0;
        for (int y = 0; y < box.sizeY; y++) {
            for (int z = 0; z < box.sizeZ; z++) {
                for (int x = 0; x < box.sizeX; x++, block++) {
                    if ((MemoryUtil.memGetByte(box.facesPtr + block) & VsShipVoxelCache.HULL) == 0) continue;
                    final long cell = x + box.reach + (long) width * (z + box.reach + (long) depth * (y + box.reach));
                    MemoryUtil.memPutInt(cells + cell * 4L, LAMP_HULL);
                }
            }
        }
        final long exits = box.voxels.exitPointer();
        for (int i = 0; i < box.voxels.exitCount(); i++) {
            final int word0 = MemoryUtil.memGetInt(exits + i * 8L), word1 = MemoryUtil.memGetInt(exits + i * 8L + 4L);
            // Exit cells are counted from one outside the ship.
            final int x = (word0 & 0xFFFF) - 1 + box.reach, y = (word0 >>> 16) - 1 + box.reach,
                z = (word1 & 0xFFFF) - 1 + box.reach;
            final int light = Math.min((word1 >>> 16 & 0xFF) * 16, 240);
            final long at = cells + (x + (long) width * (z + (long) depth * y)) * 4L;
            if (MemoryUtil.memGetInt(at) == LAMP_HULL) continue;
            MemoryUtil.memPutInt(at, light | light << 8);
        }
    }

    private static void bind(final int index, final int buffer) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, buffer);
    }

    private static int upload(int buffer, final long bytes, final long data) {
        if (buffer == 0) buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
        GL15.nglBufferData(GL43.GL_SHADER_STORAGE_BUFFER, bytes, data, GL15.GL_STREAM_DRAW);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        return buffer;
    }

    void delete() {
        for (final VsComputeProgram program : new VsComputeProgram[] {direct, spread, corners, flat, lampSpread, lampCorners}) {
            if (program != null) program.delete();
        }
        direct = spread = corners = flat = lampSpread = lampCorners = null;
        for (final int buffer : new int[] {shadesBuffer, tilesBuffer, blocksBuffer, lightA, lightB}) {
            if (buffer != 0) GL15.glDeleteBuffers(buffer);
        }
        shadesBuffer = tilesBuffer = blocksBuffer = lightA = lightB = 0;
        lightBytes = 0L;
        boxes.clear();
        before.clear();
        builtInto = -1;
    }
}
