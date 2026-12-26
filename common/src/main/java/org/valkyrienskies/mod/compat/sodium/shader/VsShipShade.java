package org.valkyrienskies.mod.compat.sodium.shader;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * only redone when that changes: a ship that moves or turns level costs its transform. With many tilting at once only so
 * much is redone a frame, what is furthest off first, and the rest keep the shade of the way they lay a few frames ago
 * (CELLS_A_FRAME). The boxes lie behind the flood's
 * sections in the same buffer, so that the shaders need nothing more bound; then a record per ship (RECORD_INTS), and
 * for every column of the world the ships that can matter anywhere in it ({@link #writeColumns}), all of them; and the last
 * ints of the buffer say where that is.
 *
 * <p>There is room for the boxes of only so many ships. With more, the light and shade of those farthest from the camera
 * fades out, each ship's as a whole; see {@link VsShipBudget}. Ships cut by a portal go without boxes. Where they are the
 * world's flood has the say.
 */
final class VsShipShade {
    /** What a ship is in the buffer: VsfShip in the shaders. */
    private static final int RECORD_INTS = 24;
    /** The most cells one ship's boxes can have; for all ships' together see VsShipBudget. */
    private static final int MAX_CELLS = 1 << 21;
    /** How many cells are worked out at once: what the two light buffers have to hold. */
    private static final int CELLS_AT_ONCE = 1 << 23;
    /** How often a tilting ship's shade is redone, however many frames there are; and how many cells of all ships' in a frame. */
    private static final double SHADES_A_SECOND = 60.0;
    private static final int CELLS_A_FRAME = 1 << 18;
    /** How many cells of lamplight are worked out in a frame, for ships that have just come or changed; one ship at least. */
    private static final int LAMP_CELLS_A_FRAME = 1 << 19;
    /** Ints at the end of the buffer, the first of them where the table of columns starts. */
    static final int FOOTER_INTS = 4;
    /** The columns' lists: blocks to a column's side, as a shift, and what tells an entry for a ship's lamps from its shade. */
    private static final int COLUMN = 3, OF_LAMPS = 1 << 28;
    /** As many as an entry can tell apart. */
    private static final int MAX_SHIPS = 1 << 16;
    /** How far light goes from full to none. */
    private static final int SPREADS = 14;
    private static final int TILE = VsComputeProgram.LOCAL_SIZE;
    /** VsShade in vs_shade_common.glsl. */
    private static final long SHADE_BYTES = 96L;
    /**
     * Places looked at in a cell that the edge of a tilted ship runs through, and how many when there is much to do at once;
     * and how many tops to a cell's side there are for that, see vs_shade_tops.comp.
     */
    private static final int RAYS = 64, FEW_RAYS = 24;
    private static final int TOPS = 8, FEW_TOPS = 6;
    private static final int MANY_CELLS = 1 << 17;
    private static final int LAMP_HULL = 0x80000000;

    private static final class Box {
        Place place;
        int shipIndex;
        /** Null for a ship without boxes: see ONLY_FLOOD. */
        VsShipVoxelCache.ShipVoxels voxels;
        long version;
        int sizeX, sizeY, sizeZ;
        /** How much wider the lamps' box is than the ship: how far their light goes. 0 without lamps. */
        int reach;
        boolean shades;
        /** Nothing of the world and no other ship within reach of its light. */
        boolean alone;
        /** The same, and no other ship anywhere under it or over it: the flood need not know of it. */
        boolean secluded;
        double distance, offBy;
        /** What is left of it with more ships about than there is room for, and how much the flood has of it. */
        float strength = 1.0f, flooded = 1.0f;
        final Matrix4d toBox = new Matrix4d();
        double minX, minY, minZ, maxX, maxY, maxZ;
        /** The world's up in the ship's axes that its shade is for, and the one the shade in the buffer is for. */
        final Vector3d up = new Vector3d(), builtUp = new Vector3d();
        /** The shadow's map: its directions in the ship's axes, its size, and the axis up is nearest to. See vs_shade_flat.comp. */
        final Vector3d flatX = new Vector3d(), flatY = new Vector3d();
        int flatWidth, flatHeight, nearestAxis, flatRoom;
        /** Where its boxes are, from the start of all of them: the shade's, the lamps', the map. */
        int start, room;
        boolean built, lampsBuilt;

        int shadeData() {
            return start;
        }

        int lampData() {
            return start + (shades ? words(1) : 0);
        }

        /** Last, since its size changes. */
        int flatData() {
            return lampData() + (reach > 0 ? 2 * words(reach) + coarseWords() : 0);
        }

        /** Of the most lamplight near each 4 by 4 by 4 cells; see vs_lamp_coarse.comp. */
        int coarseWords() {
            return ((((sizeX + 2 * reach) >> 2) + 1) * (((sizeY + 2 * reach) >> 2) + 1) * (((sizeZ + 2 * reach) >> 2) + 1) + 3) / 4;
        }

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
            return version == o.version && reach == o.reach && shades == o.shades;
        }
    }

    /** One place a ship shows up in. */
    record Place(long shipId, int image) { }

    private final List<Box> boxes = new ArrayList<>();
    /** Every box that has room in the buffer. */
    private final Map<Place, Box> placed = new HashMap<>();
    private final VsBufferRoom room = new VsBufferRoom();
    private int builtInto = -1;
    private int boxesAt = -1;
    private boolean warnedOfSize;
    private int[] columns = new int[0];
    private int columnInts;
    /** A hash of what the columns were last written for. */
    private long columnsOf = Long.MIN_VALUE;
    private final IntArrayList entries = new IntArrayList();

    private VsComputeProgram tops, direct, spread, corners, flat, lampSpread, lampCorners, lampCoarse;
    /** For -Dvs.floodtrace: where to say how long each step takes, or null. */
    VsGpuTimes times;
    private int shadesBuffer, tilesBuffer, blocksBuffer, topsBuffer, lightA, lightB;
    private long lightBytes, topsBytes;

    void begin() {
        boxes.clear();
    }

    /** {@code shades}: whether ships block the world's sky light at all. {@code shipIndex}: as the shaders know the ship being drawn. */
    void add(final long shipId, final int shipIndex, final ShipImage image, final VsShipVoxelCache.ShipVoxels voxels,
        final boolean shades) {
        final int reach = voxels.exitCount() == 0 ? 0 : Math.min(voxels.maxExitLevel(), 15);
        if (!shades && reach == 0) return;
        final Box box = new Box();
        box.place = new Place(shipId, image.index());
        box.shipIndex = shipIndex;
        box.version = voxels.version;
        box.reach = reach;
        box.shades = shades;
        final int margin = Math.max(reach, 1);
        final boolean tooLarge = (long) (voxels.sizeX + 2 * margin) * (voxels.sizeY + 2 * margin) * (voxels.sizeZ + 2 * margin) > MAX_CELLS;
        if (tooLarge && !warnedOfSize) {
            warnedOfSize = true;
            LoggerFactory.getLogger("VS2").warn("Ship {} is too large for its light to be worked out on its own grid; the "
                + "world's is used around it", shipId);
        }
        if (image.isCut() || tooLarge) {
            final AABBdc bounds = image.bounds();
            if (bounds == null) return;
            box.minX = bounds.minX();
            box.minY = bounds.minY();
            box.minZ = bounds.minZ();
            box.maxX = bounds.maxX();
            box.maxY = bounds.maxY();
            box.maxZ = bounds.maxZ();
            boxes.add(box);
            return;
        }
        box.voxels = voxels;
        box.sizeX = voxels.sizeX;
        box.sizeY = voxels.sizeY;
        box.sizeZ = voxels.sizeZ;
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
        boxes.add(box);
    }

    /** Ships whose lamplight is still to be worked out. */
    private int lampsLeft;
    private long rounds;

    /** What {@link #update} writes that does not follow from where the ships are and what they are made of. */
    long state() {
        // Another one every time while there is more to do.
        long state = boxes.size() * 31L + boxesAt + (lampsLeft > 0 ? ++rounds * 7919L : 0L);
        for (final Box box : boxes) {
            state = state * 31L + box.shipIndex;
            state = state * 31L + (box.alone ? 1 : 0) + (box.shades ? 2 : 0) + 4L * box.version;
            state = state * 31L + Float.floatToRawIntBits(box.strength);
            state = state * 31L + Float.floatToRawIntBits(box.flooded);
            state = state * 31L + box.start;
            // A ship may have come to rest with its shade still to be redone.
            state = state * 31L + box.up.hashCode();
        }
        return state;
    }

    /** Lets those ships go that are too far from the camera to have room, fading out the ones before them. */
    void fade(final double cameraX, final double cameraY, final double cameraZ) {
        final VsShipBudget budget = new VsShipBudget(VsShipBudget.cells);
        for (final Box box : boxes) {
            box.distance = VsShipBudget.distance(cameraX, cameraY, cameraZ, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
            // The lamps' box has two planes.
            budget.add(box.distance, box.voxels == null ? 0L : (box.shades ? box.cells(1) : 0L) + (box.reach > 0 ? 2L * box.cells(box.reach) : 0L));
        }
        budget.settle();
        for (final Box box : boxes) box.strength = budget.share(box.distance);
        boxes.removeIf(box -> box.strength <= 0.0f);
        if (boxes.size() > MAX_SHIPS) {
            boxes.sort(java.util.Comparator.comparingDouble(box -> box.distance));
            boxes.subList(MAX_SHIPS, boxes.size()).clear();
        }
    }

    /** Of the ships that have tilted, picks those that keep the shade they have for this frame; see CELLS_A_FRAME. */
    private void keepSomeShades(final Map<Place, Box> before) {
        final long now = System.nanoTime();
        final double passed = Math.min(1.0, (now - keptAt) * 1.0e-9);
        keptAt = now;
        tilted.clear();
        tiltedCells = 0L;
        long cells = 0L;
        for (final Box box : boxes) {
            if (box.voxels == null || !box.shades) continue;
            final Box last = before.get(box.place);
            if (last == null || !last.built || !box.sameShape(last)) continue;
            box.offBy = box.up.distanceSquared(last.builtUp);
            if (box.offBy < SAME_UP) continue;
            tilted.add(box);
            cells += box.cells(1);
        }
        tiltedCells = cells;
        // So much as has all of them done in a sixtieth of a second, those furthest off first. What one takes beyond what
        // there is is made up for before the next.
        credit = Math.min(credit + cells * passed * SHADES_A_SECOND, Math.min(cells, CELLS_A_FRAME));
        tilted.sort((a, b) -> Double.compare(b.offBy, a.offBy));
        for (final Box box : tilted) {
            if (credit > 0.0) {
                credit -= box.cells(1);
                continue;
            }
            box.up.set(before.get(box.place).builtUp);
            box.layFlat();
        }
    }

    private long keptAt = System.nanoTime();
    private double credit;
    /** Of all that tilt, whether or not it is their turn. */
    private long tiltedCells;
    private static final double SAME_UP = 1.0e-10;
    private final List<Box> tilted = new ArrayList<>();

    /** Settles where each ship's boxes go. Returns the ints that all this takes behind the sections. */
    int layOut() {
        final Map<Place, Box> before = new HashMap<>(placed);
        placed.clear();
        keepSomeShades(before);
        for (final Box box : boxes) {
            if (box.voxels == null) continue;
            final Box last = before.get(box.place);
            // The map grows and shrinks as the ship tilts; it gets some room, so that the boxes need not move each time.
            if (last == null || !box.sameShape(last) || box.shades && box.flatWords() > last.flatRoom) continue;
            before.remove(box.place);
            box.start = last.start;
            box.room = last.room;
            box.flatRoom = last.flatRoom;
            box.built = last.built;
            box.lampsBuilt = last.lampsBuilt;
            box.builtUp.set(last.builtUp);
            placed.put(box.place, box);
        }
        for (final Box gone : before.values()) room.free(gone.start);
        for (final Box box : boxes) {
            if (box.voxels == null || placed.containsKey(box.place)) continue;
            box.flatRoom = box.shades ? box.flatWords() + box.flatWords() / 4 + 16 : 0;
            box.room = box.flatData() - box.start + box.flatRoom;
            box.start = room.allocate(box.room);
            placed.put(box.place, box);
        }
        boxesAt = room.end();
        writeColumns();
        return boxesAt + boxes.size() * RECORD_INTS + columnInts + FOOTER_INTS;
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
        // From west to east, so that each is only held against those that begin before it ends.
        final Box[] ships = boxes.toArray(new Box[0]);
        java.util.Arrays.sort(ships, java.util.Comparator.comparingDouble(box -> box.minX));
        for (final Box box : ships) box.alone = box.secluded = box.voxels != null;
        for (int i = 0; i < ships.length; i++) {
            final Box a = ships[i];
            for (int k = i + 1; k < ships.length && ships[k].minX - NEAR <= a.maxX; k++) {
                final Box b = ships[k];
                if (b.minZ - NEAR > a.maxZ || b.maxZ + NEAR < a.minZ) continue;
                a.secluded = b.secluded = false;
                // A ship far above shades it too.
                if (b.maxY + NEAR >= a.minY) a.alone = false;
                if (a.maxY + NEAR >= b.minY) b.alone = false;
            }
        }
        for (final Box box : ships) {
            for (int z = (int) Math.floor(box.minZ - NEAR) >> 4; z <= (int) Math.floor(box.maxZ + NEAR) >> 4 && box.alone; z++) {
                for (int x = (int) Math.floor(box.minX - NEAR) >> 4; x <= (int) Math.floor(box.maxX + NEAR) >> 4 && box.alone; x++) {
                    final long chunk = net.minecraft.world.level.ChunkPos.asLong(x, z);
                    if (!ground.containsKey(chunk)) ground.put(chunk, highest(level, x, z));
                    box.alone = ground.get(chunk) + NEAR <= box.minY;
                }
            }
            box.secluded &= box.alone;
        }
        wantsFlood.clear();
        for (final Box box : ships) if (!box.secluded) wantsFlood.set(box.shipIndex);
    }

    /**
     * How much of each ship the flood has, for the shaders to know where it has nothing to say: {@code share}, but all of one
     * that the flood need not know of.
     */
    void setFlooded(final it.unimi.dsi.fastutil.objects.Object2FloatFunction<Place> share) {
        for (final Box box : boxes) box.flooded = Math.min(box.strength, box.secluded ? 1.0f : share.getFloat(box.place));
    }

    /** Whether the flood may have something to add to what a ship makes of the light by itself, by its index. */
    boolean wantsFlood(final int shipIndex) {
        return wantsFlood.get(shipIndex);
    }

    private final java.util.BitSet wantsFlood = new java.util.BitSet();

    boolean isEmpty() {
        return boxes.isEmpty();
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
     * The ships that can matter in each column of 8 by 8 blocks, as vsf_column reads them: the first column's x, how many x
     * there are, where the records are, and for each x where its row is; a row is the first z, how many, and for each where its list is; a list is how
     * many entries, and two ints for each. Positions are from the start of the table here;
     * {@link #update} adds where that is. 0 stands for nothing.
     *
     * <p>A ship's shadow goes straight down, however far, so it is in one list for all of a column's height.
     */
    private void writeColumns() {
        long where = boxes.size();
        for (final Box box : boxes) {
            where = where * 31L + Double.doubleToLongBits(box.minX);
            where = where * 31L + Double.doubleToLongBits(box.minY);
            where = where * 31L + Double.doubleToLongBits(box.minZ);
            where = where * 31L + Double.doubleToLongBits(box.maxX);
            where = where * 31L + Double.doubleToLongBits(box.maxY);
            where = where * 31L + Double.doubleToLongBits(box.maxZ);
            where = where * 31L + box.reach * 4 + (box.shades ? 2 : 0) + (box.voxels == null ? 1 : 0);
        }
        if (where == columnsOf) return;
        columnsOf = where;
        // A triangle's corners look 1.5 blocks past themselves, half a block out of its face.
        final double margin = 2.5;
        // Four ints for every ship in every column: x, z, and the two of its entry. One for its shade, straight down however
        // far, and one for its lamps, or for all of one without boxes.
        entries.clear();
        for (int i = 0; i < boxes.size(); i++) {
            final Box box = boxes.get(i);
            if (box.voxels == null) {
                addEntries(box, i, 15.0 + margin, height(box.minY - 15.0 - margin));
                continue;
            }
            if (box.shades) addEntries(box, i, margin, Short.MIN_VALUE);
            if (box.reach > 0) addEntries(box, i | OF_LAMPS, box.reach + margin, height(box.minY - box.reach - margin));
        }
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE;
        for (int k = 0; k < entries.size(); k += 4) {
            x0 = Math.min(x0, entries.getInt(k));
            x1 = Math.max(x1, entries.getInt(k));
        }
        columnInts = 0;
        if (entries.isEmpty()) return;
        // How far each row goes, then where its lists are, then the lists.
        final int width = x1 - x0 + 1;
        final int[] from = new int[width], to = new int[width], row = new int[width];
        java.util.Arrays.fill(from, Integer.MAX_VALUE);
        java.util.Arrays.fill(to, Integer.MIN_VALUE);
        for (int k = 0; k < entries.size(); k += 4) {
            final int x = entries.getInt(k) - x0, z = entries.getInt(k + 1);
            from[x] = Math.min(from[x], z);
            to[x] = Math.max(to[x], z);
        }
        int size = 3 + width;
        for (int x = 0; x < width; x++) {
            if (from[x] > to[x]) continue;
            row[x] = size;
            size += 2 + to[x] - from[x] + 1;
        }
        final int lists = size;
        final int most = lists + entries.size() / 4 * 3;
        if (columns.length < most) columns = new int[most + most / 2];
        java.util.Arrays.fill(columns, 0, most, 0);
        columns[0] = x0;
        columns[1] = width;
        for (int x = 0; x < width; x++) {
            columns[3 + x] = row[x];
            if (row[x] == 0) continue;
            columns[row[x]] = from[x];
            columns[row[x] + 1] = to[x] - from[x] + 1;
        }
        // Counts first, in the places the lists' positions go.
        for (int k = 0; k < entries.size(); k += 4) {
            final int x = entries.getInt(k) - x0;
            columns[row[x] + 2 + entries.getInt(k + 1) - from[x]]++;
        }
        for (int at = 0, x = 0; x < width; x++) {
            if (row[x] == 0) continue;
            for (int z = 0; z <= to[x] - from[x]; z++) {
                at = row[x] + 2 + z;
                final int count = columns[at];
                columns[at] = count == 0 ? 0 : size;
                if (count > 0) size += 1 + 2 * count;
            }
        }
        for (int k = 0; k < entries.size(); k += 4) {
            final int x = entries.getInt(k) - x0;
            final int list = columns[row[x] + 2 + entries.getInt(k + 1) - from[x]];
            final int n = columns[list]++;
            columns[list + 1 + 2 * n] = entries.getInt(k + 2);
            columns[list + 2 + 2 * n] = entries.getInt(k + 3);
        }
        columnInts = size;
    }

    /** An entry in every column within {@code far} of a ship's box, from {@code low} up; see vsf_column for what is in one. */
    private void addEntries(final Box box, final int what, final double far, final int low) {
        final int minX = (int) Math.floor(box.minX - far), maxX = (int) Math.floor(box.maxX + far),
            minZ = (int) Math.floor(box.minZ - far), maxZ = (int) Math.floor(box.maxZ + far);
        final int heights = low & 0xFFFF | height(box.maxY + far) << 16;
        final int last = (1 << COLUMN) - 1;
        for (int x = minX >> COLUMN; x <= maxX >> COLUMN; x++) {
            final int fromX = Math.max(minX - (x << COLUMN), 0), toX = Math.min(maxX - (x << COLUMN), last);
            for (int z = minZ >> COLUMN; z <= maxZ >> COLUMN; z++) {
                final int fromZ = Math.max(minZ - (z << COLUMN), 0), toZ = Math.min(maxZ - (z << COLUMN), last);
                entries.add(x);
                entries.add(z);
                entries.add(what | fromX << 16 | toX << 19 | fromZ << 22 | toZ << 25);
                entries.add(heights);
            }
        }
    }

    private static int height(final double y) {
        return Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, (int) Math.floor(y)));
    }

    /** Puts where things are in the buffer in place of where they are in the table. {@code at}: where the table is. */
    private void placeColumns(final int[] out, final int offset, final int at, final int records) {
        System.arraycopy(columns, 0, out, offset, columnInts);
        out[offset + 2] = records;
        final int width = columns[1];
        for (int x = 0; x < width; x++) {
            final int row = columns[3 + x];
            if (row == 0) continue;
            out[offset + 3 + x] = at + row;
            for (int z = 0; z < columns[row + 1]; z++) {
                final int list = columns[row + 2 + z];
                if (list == 0) continue;
                out[offset + row + 2 + z] = at + list;
            }
        }
    }

    /**
     * Writes the records and columns, and redoes the boxes that need it. Uses the shader storage bindings 0 to 6.
     *
     * @param sections the buffer with the flood's sections, {@code tail} the int in it the boxes start at, {@code size} how
     *     many it has, and {@code generation} a number that changes whenever the buffer loses its contents
     */
    void update(final int sections, final int tail, final int size, final int generation) {
        if (generation != builtInto) {
            builtInto = generation;
            for (final Box box : boxes) box.built = box.lampsBuilt = false;
        }
        final List<Box> shade = new ArrayList<>(), lamps = new ArrayList<>();
        int lampCells = 0;
        lampsLeft = 0;
        for (final Box box : boxes) {
            if (box.voxels == null) continue;
            if (box.reach > 0 && !box.lampsBuilt) {
                if (lampCells > 0 && lampCells + box.cells(box.reach) > LAMP_CELLS_A_FRAME) {
                    lampsLeft++;
                } else {
                    lampCells += box.cells(box.reach);
                    lamps.add(box);
                    box.lampsBuilt = true;
                }
            }
            if (box.shades && (!box.built || box.up.distanceSquared(box.builtUp) >= SAME_UP)) {
                shade.add(box);
                box.builtUp.set(box.up);
            }
            box.built = true;
        }
        final int recordsAt = tail + boxesAt, table = recordsAt + boxes.size() * RECORD_INTS;
        final int[] head = new int[boxes.size() * RECORD_INTS + columnInts];
        for (int i = 0; i < boxes.size(); i++) writeRecord(boxes.get(i), head, i * RECORD_INTS, tail);
        if (columnInts > 0) placeColumns(head, boxes.size() * RECORD_INTS, table, recordsAt);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, sections);
        if (head.length > 0) GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER, recordsAt * 4L, head);
        GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER, (size - FOOTER_INTS) * 4L, new int[] {columnInts > 0 ? table : 0, 0, 0, 0});
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);

        step("records");
        if (shade.isEmpty() && lamps.isEmpty()) return;
        if (direct == null) {
            tops = VsComputeProgram.load("vs_shade_tops.comp");
            direct = VsComputeProgram.load("vs_shade_direct.comp");
            spread = VsComputeProgram.load("vs_shade_spread.comp");
            corners = VsComputeProgram.load("vs_shade_corners.comp");
            flat = VsComputeProgram.load("vs_shade_flat.comp");
            lampSpread = VsComputeProgram.load("vs_lamp_spread.comp");
            lampCorners = VsComputeProgram.load("vs_lamp_corners.comp");
            lampCoarse = VsComputeProgram.load("vs_lamp_coarse.comp");
        }
        inParts(shade, false, sections, tail);
        inParts(lamps, true, sections, tail);
    }

    /** {@link #build} for some ships at a time, however many there are. */
    private void inParts(final List<Box> ships, final boolean lamps, final int sections, final int tail) {
        for (int first = 0, last; first < ships.size(); first = last) {
            long cells = 0L;
            for (last = first; last < ships.size() && (last == first || cells < CELLS_AT_ONCE); last++) {
                cells += ships.get(last).cells(lamps ? ships.get(last).reach : 1);
            }
            build(ships.subList(first, last), lamps, sections, tail);
        }
    }

    private static void writeRecord(final Box box, final int[] out, final int at, final int tail) {
        // Positions are taken from the block the box's own corner is in: the same small numbers wherever the ship is.
        final boolean only = box.voxels == null;
        final Vector3d corner = only ? new Vector3d(box.minX, box.minY, box.minZ)
            : new Matrix4d(box.toBox).invertAffine().transformPosition(new Vector3d());
        final int ox = (int) Math.floor(corner.x), oy = (int) Math.floor(corner.y), oz = (int) Math.floor(corner.z);
        final Vector3d move = only ? corner.sub(ox, oy, oz) : box.toBox.transformPosition(new Vector3d(ox, oy, oz));
        final Quaterniond turn = only ? new Quaterniond() : box.toBox.getNormalizedRotation(new Quaterniond());
        final double[] floats = {turn.x, turn.y, turn.z, turn.w, move.x, move.y, move.z,
            only ? 1.0 : box.toBox.getScale(new Vector3d()).x};
        for (int i = 0; i < floats.length; i++) out[at + i] = Float.floatToRawIntBits((float) floats[i]);
        final int x = only ? (int) Math.ceil(box.maxX - box.minX) : box.sizeX + 2,
            y = only ? (int) Math.ceil(box.maxY - box.minY) : box.sizeY + 2,
            z = only ? (int) Math.ceil(box.maxZ - box.minZ) : box.sizeZ + 2;
        out[at + 8] = x | y << 16;
        out[at + 9] = z | (only ? 0 : box.reach) << 16 | box.nearestAxis << 24;
        out[at + 10] = tail + box.shadeData();
        out[at + 11] = ox;
        out[at + 12] = oy;
        out[at + 13] = oz;
        out[at + 14] = only || !box.shades ? 0 : box.flatWidth | box.flatHeight << 16;
        out[at + 15] = Float.floatToRawIntBits(box.strength);
        out[at + 16] = box.shipIndex;
        out[at + 17] = box.alone ? 1 : 0;
        out[at + 18] = Float.floatToRawIntBits(box.flooded);
        for (int i = 0; i < 3; i++) out[at + 19 + i] = Float.floatToRawIntBits((float) box.up.get(i));
        out[at + 22] = !only && box.reach > 0 && box.lampsBuilt ? tail + box.lampData() : 0;
        out[at + 23] = tail + box.flatData();
    }

    /** Works these ships' shade out, or with {@code lamps} their lamplight. */
    private void build(final List<Box> ships, final boolean lamps, final int sections, final int tail) {
        int blockInts = 0, cells = 0, flatCells = 0, cellTiles = 0, wordTiles = 0, flatTiles = 0, flatWordTiles = 0;
        for (final Box box : ships) {
            final int margin = lamps ? box.reach : 1;
            blockInts += (box.sizeX * box.sizeY * box.sizeZ + 3) / 4;
            cells += box.cells(margin);
            cellTiles += (box.cells(margin) + TILE - 1) / TILE;
            wordTiles += (box.words(margin) + TILE - 1) / TILE;
            if (lamps) continue;
            // The maps' cells come behind the boxes' in the same buffers.
            cells += box.flatWidth * box.flatHeight;
            flatCells += box.flatWidth * box.flatHeight;
            flatTiles += (box.flatWidth * box.flatHeight + TILE - 1) / TILE;
            flatWordTiles += (box.flatWords() + TILE - 1) / TILE;
        }
        final boolean many = Math.max(cells, lamps ? 0L : tiltedCells) > MANY_CELLS;
        int perSide = many ? FEW_TOPS : TOPS;
        // As many groups as every driver runs at once.
        while (perSide > 1 && (long) flatCells * perSide * perSide / TILE + ships.size() > 65535L) perSide--;
        final IntArrayList topTiles = new IntArrayList();
        int topsAt = 0;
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
                MemoryUtil.memPutInt(at + 20, tail + (lamps ? box.lampData() : box.shadeData()));
                MemoryUtil.memPutInt(at + 24, margin);
                MemoryUtil.memPutInt(at + 28, topsAt);
                MemoryUtil.memPutFloat(at + 32, (float) box.up.x);
                MemoryUtil.memPutFloat(at + 36, (float) box.up.y);
                MemoryUtil.memPutFloat(at + 40, (float) box.up.z);
                MemoryUtil.memPutFloat(at + 44, 0.0f);
                MemoryUtil.memPutInt(at + 48, box.flatWidth);
                MemoryUtil.memPutInt(at + 52, box.flatHeight);
                MemoryUtil.memPutInt(at + 56, cellAt + box.cells(margin));
                MemoryUtil.memPutInt(at + 60, tail + box.flatData());
                putVector(at + 64, box.flatX);
                putVector(at + 80, box.flatY);
                final int count = box.sizeX * box.sizeY * box.sizeZ;
                MemoryUtil.memCopy(box.voxels.facesPtr, blocks + blocksAt * 4L, count);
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
                final int topsOfIt = box.flatWidth * box.flatHeight * perSide * perSide;
                topsAt += topsOfIt;
                for (int c = 0; c < topsOfIt; c += TILE) {
                    topTiles.add(i);
                    topTiles.add(c);
                }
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
            if (topsAt * 4L > topsBytes) {
                topsBytes = topsAt * 5L;
                topsBuffer = upload(topsBuffer, topsBytes, MemoryUtil.NULL);
            }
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
            bind(2, blocksBuffer);
            bind(3, lightA);
            bind(4, lightB);
            bind(5, sections);
            final int rays = many ? FEW_RAYS : RAYS;
            if (!lamps) {
                bind(6, topsBuffer);
                uploadTiles(topTiles);
                tops.bind();
                tops.set("u_Tops", perSide);
                GL43.glDispatchCompute(topTiles.size() / 2, 1, 1);
                GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                step("tops");
            }
            tilesBuffer = upload(tilesBuffer, cellTiles * 8L, tiles);
            bind(1, tilesBuffer);
            if (!lamps) {
                direct.bind();
                direct.set("u_Tops", perSide);
                direct.set("u_Rays", rays);
                GL43.glDispatchCompute(cellTiles, 1, 1);
                GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                step("direct");
            }
            (lamps ? lampSpread : spread).bind();
            spread(cellTiles);
            step(lamps ? "lamps" : "spread");
            tilesBuffer = upload(tilesBuffer, wordTiles * 8L, tiles + cellTiles * 8L);
            bind(1, tilesBuffer);
            (lamps ? lampCorners : corners).bind();
            GL43.glDispatchCompute(wordTiles, 1, 1);
            step("corners");
            if (lamps) {
                GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                final IntArrayList coarseTiles = new IntArrayList();
                for (int i = 0; i < ships.size(); i++) {
                    for (int w = 0; w < ships.get(i).coarseWords(); w += TILE) {
                        coarseTiles.add(i);
                        coarseTiles.add(w);
                    }
                }
                uploadTiles(coarseTiles);
                lampCoarse.bind();
                GL43.glDispatchCompute(coarseTiles.size() / 2, 1, 1);
            }
            if (!lamps) {
                tilesBuffer = upload(tilesBuffer, flatTiles * 8L, tiles + (cellTiles + wordTiles) * 8L);
                bind(1, tilesBuffer);
                flat.bind();
                flat.set("u_Tops", perSide);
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
                step("map");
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

    private void uploadTiles(final IntArrayList tiles) {
        final long list = MemoryUtil.nmemAllocChecked(tiles.size() * 4L);
        try {
            MemoryUtil.memIntBuffer(list, tiles.size()).put(tiles.elements(), 0, tiles.size());
            tilesBuffer = upload(tilesBuffer, tiles.size() * 4L, list);
        } finally {
            MemoryUtil.nmemFree(list);
        }
        bind(1, tilesBuffer);
    }

    private void step(final String name) {
        if (times != null) times.step(name);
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
                    if ((MemoryUtil.memGetByte(box.voxels.facesPtr + block) & VsShipVoxelCache.HULL) == 0) continue;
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
        for (final VsComputeProgram program : new VsComputeProgram[] {tops, direct, spread, corners, flat, lampSpread, lampCorners, lampCoarse}) {
            if (program != null) program.delete();
        }
        tops = direct = spread = corners = flat = lampSpread = lampCorners = lampCoarse = null;
        for (final int buffer : new int[] {shadesBuffer, tilesBuffer, blocksBuffer, topsBuffer, lightA, lightB}) {
            if (buffer != 0) GL15.glDeleteBuffers(buffer);
        }
        shadesBuffer = tilesBuffer = blocksBuffer = topsBuffer = lightA = lightB = 0;
        lightBytes = topsBytes = 0L;
        boxes.clear();
        placed.clear();
        room.clear();
        builtInto = -1;
    }
}
