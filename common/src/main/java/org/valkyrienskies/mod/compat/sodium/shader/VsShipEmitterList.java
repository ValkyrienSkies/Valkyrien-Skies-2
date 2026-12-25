package org.valkyrienskies.mod.compat.sodium.shader;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

import com.mojang.blaze3d.platform.GlStateManager;

import net.minecraft.world.level.LevelAccessor;

import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBic;

import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.render.ShipImage;

/**
 * Per-frame list of every ship voxel that emits light, packed as
 * {@code vec4(worldX, worldY, worldZ, lightLevel)} entries into a buffer
 * texture. The shader iterates this list per fragment and computes
 * {@code max(0, L - distance(fragment, emitter))}, taking the max across all
 * emitters — so the lighting tracks ship motion at sub-block precision (the
 * world coords are continuous floats, not grid-quantized).
 *
 * <p>This replaces the BFS-based block-light dilation in
 * {@link VsWorldFromShipLightStorage} when smoothness is more important than
 * occluder-respecting propagation. The emitter list ignores opaque blocks —
 * light goes through walls — so it's the right tool when "occlusion" is off
 * and only the warm glow on nearby surfaces is wanted.
 */
public class VsShipEmitterList {
    /**
     * Emitters kept per frame, the nearest to the camera: 32 KB of them in the buffer (2 RGBA32F texels each: position+light,
     * ship rotation). Entities are lit by all, the shaders loop over MAX_RENDER_EMITTERS of them, which come first and are
     * the nearest. The last fifth of either grows dimmer with distance, down to nothing where the first one is that is
     * left out ({@link VsShipBudget}), so none is seen to go.
     */
    public static final int MAX_EMITTERS = 1024;
    public static final int MAX_RENDER_EMITTERS = 128;
    private static final int BYTES_PER_EMITTER = 32; // 8 floats: vec4(worldX, worldY, worldZ, lightLevel) + vec4(qx, qy, qz, qw)
    private static final int CAPACITY_BYTES = MAX_EMITTERS * BYTES_PER_EMITTER + ShipEmitterBounds.MASKED_HEADER_BYTES;

    private static final int RING_SLOTS = 3;
    private static final double[] NO_EMITTERS = new double[0];

    private long arenaPtr;
    private long lastUploadedPtr;
    private int count = 0;
    private int lastUploadedCount = -1;
    /** Every emitter there is, eight floats each as in the buffer; and whether the kept ones are still to be picked. */
    private it.unimi.dsi.fastutil.floats.FloatArrayList all = new it.unimi.dsi.fastutil.floats.FloatArrayList(),
        settled = new it.unimi.dsi.fastutil.floats.FloatArrayList();
    private boolean unsettled, unsorted, notUploaded;
    private double settledX, settledY, settledZ;
    private volatile Cubes cubes = Cubes.NONE;
    private double cameraX, cameraY, cameraZ;

    private final int[] buffers = new int[RING_SLOTS];
    private final int[] textures = new int[RING_SLOTS];
    private final int[] currentByteSizes = new int[RING_SLOTS];
    private int ringSlot = 0;

    private final Vector3d scratch = new Vector3d();

    public VsShipEmitterList() {
        arenaPtr = MemoryUtil.nmemAlloc(CAPACITY_BYTES);
        lastUploadedPtr = MemoryUtil.nmemAlloc(ShipEmitterBounds.HEADER_OFFSET);
    }

    public void delete() {
        if (arenaPtr != 0L) {
            MemoryUtil.nmemFree(arenaPtr);
            arenaPtr = 0L;
        }
        if (lastUploadedPtr != 0L) {
            MemoryUtil.nmemFree(lastUploadedPtr);
            lastUploadedPtr = 0L;
        }
        for (int i = 0; i < RING_SLOTS; i++) {
            if (buffers[i] != 0) {
                GL15.glDeleteBuffers(buffers[i]);
                buffers[i] = 0;
            }
            if (textures[i] != 0) {
                GL11.glDeleteTextures(textures[i]);
                textures[i] = 0;
            }
            currentByteSizes[i] = 0;
        }
        lastUploadedCount = -1;
        ringSlot = 0;
    }

    public void beginFrame() {
        beginFrame(cameraX, cameraY, cameraZ);
    }

    /** The camera's position, for which emitters to keep when there are too many. */
    public void beginFrame(final double cameraX, final double cameraY, final double cameraZ) {
        this.cameraX = cameraX;
        this.cameraY = cameraY;
        this.cameraZ = cameraZ;
        // What was there is kept to see whether anything is another way now.
        if (!unsettled) {
            final var before = settled;
            settled = all;
            all = before;
        }
        all.clear();
        unsettled = true;
    }

    public boolean isEmpty() {
        return all.isEmpty();
    }

    public int size() {
        return Math.min(all.size() / 8, MAX_EMITTERS);
    }

    /** Once all are in: {@link #maxLightAt} knows of them from then on. On the render thread only, as all but that. */
    public void settle() {
        if (!unsettled) return;
        unsettled = false;
        final int found = all.size() / 8;
        final boolean cameraMoved = cameraX != settledX || cameraY != settledY || cameraZ != settledZ;
        final boolean changed = !all.equals(settled);
        if (changed || cameraMoved && found > MAX_RENDER_EMITTERS) unsorted = notUploaded = true;
        settledX = cameraX;
        settledY = cameraY;
        settledZ = cameraZ;
        if (!changed && !(cameraMoved && found > MAX_EMITTERS)) return;
        final VsShipBudget kept = found > MAX_EMITTERS ? new VsShipBudget(MAX_EMITTERS) : null;
        for (int i = 0; kept != null && i < found; i++) kept.add(distance(i), 1L);
        if (kept != null) kept.settle();
        final float[] levels = new float[found];
        for (int i = 0; i < found; i++) levels[i] = all.getFloat(i * 8 + 3) * (kept == null ? 1.0f : kept.share(distance(i)));
        cubes = new Cubes(all.toFloatArray(), levels);
    }

    /**
     * Where the emitters are, for the light of a place: a look at the few cubes of SIZE blocks within a lamp's reach
     * instead of at a thousand lamps. With 27 ships' chests and heads to light that was a third of the render thread's frame.
     *
     * <p>Never changed once it is there: Flywheel asks for the light of its block entities from many threads.
     */
    private static final class Cubes {
        private static final int SIZE = 16;
        static final Cubes NONE = new Cubes(new float[0], new float[0]);
        /** Eight floats each as in the buffer, and the light of each for entities. */
        private final float[] emitters, levels;
        /** The first in each cube, and after each the next in the same. */
        private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap first;
        private final int[] next;

        Cubes(final float[] emitters, final float[] levels) {
            this.emitters = emitters;
            this.levels = levels;
            first = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
            first.defaultReturnValue(-1);
            next = new int[levels.length];
            for (int i = 0; i < levels.length; i++) {
                if (levels[i] <= 0.0f) continue;
                next[i] = first.put(cube(at(emitters[i * 8]), at(emitters[i * 8 + 1]), at(emitters[i * 8 + 2])), i);
            }
        }

        private static int at(final double x) {
            return (int) Math.floor(x / SIZE);
        }

        private static long cube(final int x, final int y, final int z) {
            return net.minecraft.core.BlockPos.asLong(x, y, z);
        }

        int maxLightAt(final double x, final double y, final double z) {
            if (first.isEmpty()) return 0;
            int best = 0;
            final int x1 = at(x + 15.0), y1 = at(y + 15.0), z1 = at(z + 15.0);
            for (int cz = at(z - 15.0); cz <= z1; cz++) {
                for (int cy = at(y - 15.0); cy <= y1; cy++) {
                    for (int cx = at(x - 15.0); cx <= x1; cx++) {
                        for (int i = first.get(cube(cx, cy, cz)); i >= 0; i = next[i]) {
                            if (levels[i] <= best) continue;
                            final int k = i * 8;
                            final double dx = x - emitters[k], dy = y - emitters[k + 1], dz = z - emitters[k + 2];
                            // Straight there is never further than along the axes, and most are too far even so.
                            if (dx * dx + dy * dy + dz * dz >= levels[i] * levels[i]) continue;
                            final double distance = inShipAxes(dx, dy, dz,
                                emitters[k + 4], emitters[k + 5], emitters[k + 6], emitters[k + 7]);
                            best = Math.max(best, (int) Math.floor(levels[i] - distance));
                        }
                    }
                }
            }
            return best;
        }
    }

    private double distance(final int i) {
        final double x = all.getFloat(i * 8) - cameraX, y = all.getFloat(i * 8 + 1) - cameraY, z = all.getFloat(i * 8 + 2) - cameraZ;
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** Picks the emitters to keep and lays them out as the shaders read them. */
    private void sort() {
        settle();
        if (!unsorted) return;
        unsorted = false;
        final int found = all.size() / 8;
        final VsShipBudget rendered = found > MAX_RENDER_EMITTERS ? new VsShipBudget(MAX_RENDER_EMITTERS) : null;
        for (int i = 0; rendered != null && i < found; i++) rendered.add(distance(i), 1L);
        if (rendered != null) rendered.settle();
        count = 0;
        // Each part in the order they came in, by ship: the bounds are of eight in a row.
        for (int part = 0; part < 2; part++) {
            for (int i = 0; i < found && count < MAX_EMITTERS; i++) {
                final float shown = rendered == null ? 1.0f : rendered.share(distance(i));
                if (shown > 0.0f != (part == 0) || cubes.levels[i] <= 0.0f) continue;
                final long at = arenaPtr + (long) count * BYTES_PER_EMITTER;
                for (int k = 0; k < 8; k++) MemoryUtil.memPutFloat(at + k * 4L, all.getFloat(i * 8 + k));
                MemoryUtil.memPutFloat(at + 12, all.getFloat(i * 8 + 3) * shown);
                count++;
            }
        }
        // size() counts the ones too that were left out for being too far off: they are there without any light.
        for (; count < size(); count++) {
            MemoryUtil.memSet(arenaPtr + (long) count * BYTES_PER_EMITTER, 0, BYTES_PER_EMITTER);
            MemoryUtil.memPutFloat(arenaPtr + (long) count * BYTES_PER_EMITTER + 28, 1.0f);
        }
    }

    /** Sample the same emitter range that the terrain shaders use. */
    public float sampleLight(final double x, final double y, final double z) {
        return sampleLight(x, y, z, false);
    }

    public float sampleLight(final double x, final double y, final double z, final boolean useShipAxes) {
        sort();
        double best = 0.0;
        for (int i = 0; i < Math.min(count, MAX_RENDER_EMITTERS); i++) {
            final long offset = arenaPtr + (long) i * BYTES_PER_EMITTER;
            final double dx = x - MemoryUtil.memGetFloat(offset);
            final double dy = y - MemoryUtil.memGetFloat(offset + 4);
            final double dz = z - MemoryUtil.memGetFloat(offset + 8);
            final double level = MemoryUtil.memGetFloat(offset + 12);
            if (Math.abs(dx) >= level || Math.abs(dy) >= level || Math.abs(dz) >= level) continue;
            final double distance = useShipAxes ? inShipAxes(dx, dy, dz, MemoryUtil.memGetFloat(offset + 16),
                MemoryUtil.memGetFloat(offset + 20), MemoryUtil.memGetFloat(offset + 24), MemoryUtil.memGetFloat(offset + 28))
                : Math.sqrt(dx * dx + dy * dy + dz * dz);
            best = Math.max(best, level - distance);
        }
        return (float) Math.min(15.0, best);
    }

    /** The Manhattan length of a vector in the axes of the ship that q turns: q^-1 applied to it, as in the fragment shaders. */
    private static double inShipAxes(final double x, final double y, final double z, final double q0, final double q1,
        final double q2, final double w) {
        final double qx = -q0, qy = -q1, qz = -q2;
        final double tx = 2.0 * (qy * z - qz * y);
        final double ty = 2.0 * (qz * x - qx * z);
        final double tz = 2.0 * (qx * y - qy * x);
        return Math.abs(x + w * tx + qy * tz - qz * ty) + Math.abs(y + w * ty + qz * tx - qx * tz)
            + Math.abs(z + w * tz + qx * ty - qy * tx);
    }

    public static double[] scanShipEmitters(final LevelAccessor level, final ClientShip ship) {
        final AABBic shipyardAabb = ship.getShipAABB();
        if (shipyardAabb == null) return NO_EMITTERS;

        final DoubleArrayList out = new DoubleArrayList();
        ship.getActiveChunksSet().forEach((cx, cz) -> {
            final var chunk = level.getChunk(cx, cz, net.minecraft.world.level.chunk.ChunkStatus.FULL, false);
            if (chunk == null) return;
            for (int sy = Math.max(level.getMinSection(), shipyardAabb.minY() >> 4);
                sy <= Math.min(level.getMaxSection() - 1, (shipyardAabb.maxY() - 1) >> 4); sy++) {
                final var section = chunk.getSection(chunk.getSectionIndex(sy << 4));
                if (!section.maybeHas(state -> state.getLightEmission() > 0)) continue;
                for (int y = Math.max(shipyardAabb.minY(), sy << 4); y < Math.min(shipyardAabb.maxY(), (sy + 1) << 4); y++)
                    for (int z = Math.max(shipyardAabb.minZ(), cz << 4); z < Math.min(shipyardAabb.maxZ(), (cz + 1) << 4); z++)
                        for (int x = Math.max(shipyardAabb.minX(), cx << 4); x < Math.min(shipyardAabb.maxX(), (cx + 1) << 4); x++) {
                            final int light = section.getBlockState(x & 15, y & 15, z & 15).getLightEmission();
                            if (light <= 0) continue;
                            out.add(x + 0.5);
                            out.add(y + 0.5);
                            out.add(z + 0.5);
                            out.add(light);
                                        }
            }
        });
        return out.isEmpty() ? NO_EMITTERS : out.toDoubleArray();
    }

    /** Appends the emitters of a ship, in shipyard coordinates, that this image of it has. */
    public void appendShipEmitters(final ShipImage image, final double[] shipyardEmitters) {
        if (shipyardEmitters.length == 0) return;

        final Matrix4dc shipToWorld = image.shipToWorld();
        final Quaterniondc rot = shipToWorld.getNormalizedRotation(new Quaterniond());
        final float qx = (float) rot.x();
        final float qy = (float) rot.y();
        final float qz = (float) rot.z();
        final float qw = (float) rot.w();

        for (int i = 0; i + 3 < shipyardEmitters.length; i += 4) {
            scratch.set(shipyardEmitters[i], shipyardEmitters[i + 1], shipyardEmitters[i + 2]);
            shipToWorld.transformPosition(scratch);
            if (!image.keeps(scratch.x, scratch.y, scratch.z)) continue;
            appendEmitter(scratch.x, scratch.y, scratch.z, (int) shipyardEmitters[i + 3], qx, qy, qz, qw);
        }
    }

    public void appendEmitter(final double worldX, final double worldY, final double worldZ, final int lightLevel,
        final float qx, final float qy, final float qz, final float qw) {
        if (lightLevel <= 0) return;
        for (final float value : new float[] {(float) worldX, (float) worldY, (float) worldZ, lightLevel, qx, qy, qz, qw}) all.add(value);
        unsettled = true;
    }

    /**
     * Brightest emitter contribution at a world block, using the same falloff the fragment shaders
     * apply: Manhattan distance taken in the emitter's owning-ship frame, so the octahedral bubble
     * lines up with the hull.
     *
     * <p>This is the CPU stand-in for the flooded grid on the GPU path, where the block-light values
     * live only in GPU memory. It deliberately ignores occlusion — it feeds entity and block-entity
     * brightness, where a readback stall would cost far more than the accuracy is worth, and it
     * matches what the shaders draw in open air. The CPU flood path keeps using the exact value from
     * {@link VsWorldFromShipLightStorage#getBlockLightAt}.
     */
    public int maxLightAt(final double worldX, final double worldY, final double worldZ) {
        return cubes.maxLightAt(worldX, worldY, worldZ);
    }

    public boolean intersectsGlobalBounds(final AABBdc worldAABB) {
        if (notUploaded || unsettled) upload();
        if (count <= 0 || worldAABB == null || arenaPtr == 0L) {
            return false;
        }
        final long global = arenaPtr + ShipEmitterBounds.GLOBAL_OFFSET;
        final float mode = MemoryUtil.memGetFloat(global + 12);
        if (mode == 0.0f) {
            return true;
        }
        final float minX = MemoryUtil.memGetFloat(global);
        final float minY = MemoryUtil.memGetFloat(global + 4);
        final float minZ = MemoryUtil.memGetFloat(global + 8);
        final float maxX = MemoryUtil.memGetFloat(global + 16);
        final float maxY = MemoryUtil.memGetFloat(global + 20);
        final float maxZ = MemoryUtil.memGetFloat(global + 24);
        return worldAABB.maxX() >= minX && worldAABB.minX() <= maxX
            && worldAABB.maxY() >= minY && worldAABB.minY() <= maxY
            && worldAABB.maxZ() >= minZ && worldAABB.minZ() <= maxZ;
    }

    /** For the shaders; {@link #bind} does it when there is something new, which is when they are to read it. */
    public void upload() {
        sort();
        notUploaded = false;
        if (lastUploadedCount == count
            && (count == 0 || memEquals(arenaPtr, lastUploadedPtr, count * BYTES_PER_EMITTER))) {
            return;
        }
        final int headerBytes = ShipEmitterBounds.writeWithMasks(arenaPtr, count);
        ringSlot = (ringSlot + 1) % RING_SLOTS;
        final int slot = ringSlot;
        ensureGlObjects(slot);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[slot]);
        final boolean respec = currentByteSizes[slot] != CAPACITY_BYTES;
        if (respec) {
            GL15.nglBufferData(GL31.GL_TEXTURE_BUFFER, CAPACITY_BYTES, MemoryUtil.NULL, GL15.GL_DYNAMIC_DRAW);
            currentByteSizes[slot] = CAPACITY_BYTES;
        }
        if (count > 0) {
            GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER, 0L, (long) count * BYTES_PER_EMITTER, arenaPtr);
        }
        GL15.nglBufferSubData(GL31.GL_TEXTURE_BUFFER, ShipEmitterBounds.HEADER_OFFSET,
            headerBytes, arenaPtr + ShipEmitterBounds.HEADER_OFFSET);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        if (respec) {
            // Some drivers cache the buffer-data-store reference at glTexBuffer
            // time; re-associate after (re)allocation so the texture sees the new
            // store.
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, textures[slot]);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buffers[slot]);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
        if (count > 0) {
            MemoryUtil.memCopy(arenaPtr, lastUploadedPtr, (long) count * BYTES_PER_EMITTER);
        }
        lastUploadedCount = count;
    }

    private static boolean memEquals(final long ptrA, final long ptrB, final int bytes) {
        int i = 0;
        for (; i + 8 <= bytes; i += 8) {
            if (MemoryUtil.memGetLong(ptrA + i) != MemoryUtil.memGetLong(ptrB + i)) {
                return false;
            }
        }
        for (; i < bytes; i++) {
            if (MemoryUtil.memGetByte(ptrA + i) != MemoryUtil.memGetByte(ptrB + i)) {
                return false;
            }
        }
        return true;
    }

    public void bind(final int textureUnit) {
        if (notUploaded || unsettled) upload();
        final int slot = ringSlot;
        ensureGlObjects(slot);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + textureUnit);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, textures[slot]);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
    }

    private void ensureGlObjects(final int slot) {
        if (buffers[slot] == 0) {
            buffers[slot] = GL15.glGenBuffers();
            // glGenBuffers only reserves a name; the buffer object itself does not exist until the
            // name is first bound, and glTexBuffer against a name that is not yet a buffer object
            // raises GL_INVALID_OPERATION. Bind once here so the association below is valid.
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffers[slot]);
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        }
        if (textures[slot] == 0) {
            textures[slot] = GL11.glGenTextures();
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, textures[slot]);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buffers[slot]);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        }
    }
}
