package org.valkyrienskies.mod.compat.sodium.light;

import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

final class ShipEmitterGrid {
    private static final int WIDTH = 4;
    private static final int HEIGHT = 2;
    private static final int CELLS = WIDTH * HEIGHT * WIDTH;
    static final int BYTES = (1 + CELLS) * 32;
    static final int WORLD = 2;
    static final int LOCAL = 3;
    private static final float TOLERANCE = 0.0005f;

    private final float[] positions = new float[128 * 4];
    private final float[] previous = new float[128 * 4];
    private final long[] masks = new long[CELLS * 2];
    private final Quaternionf rotation = new Quaternionf();
    private final Matrix3f inverse = new Matrix3f();
    private final Vector3f point = new Vector3f();
    private final Vector3f low = new Vector3f();
    private final Vector3f high = new Vector3f();
    private final Vector3f half = new Vector3f();
    private int lastCount;
    private int lastMode;
    private boolean enabled;

    int write(final long data, final int count, final long target) {
        final int mode = commonRotation(data, count) ? LOCAL : WORLD;
        if (mode == LOCAL) inverse.set(rotation.normalize().conjugate());
        final float x = MemoryUtil.memGetFloat(data);
        final float y = MemoryUtil.memGetFloat(data + 4);
        final float z = MemoryUtil.memGetFloat(data + 8);
        boolean changed = count != lastCount || mode != lastMode;
        for (int i = 0; i < count; i++) {
            final long entry = data + i * 32L;
            point.set(MemoryUtil.memGetFloat(entry) - x, MemoryUtil.memGetFloat(entry + 4) - y,
                MemoryUtil.memGetFloat(entry + 8) - z);
            if (mode == LOCAL) inverse.transform(point);
            final int at = i * 4;
            positions[at] = point.x;
            positions[at + 1] = point.y;
            positions[at + 2] = point.z;
            positions[at + 3] = MemoryUtil.memGetFloat(entry + 12);
            changed |= Math.abs(previous[at] - point.x) > TOLERANCE
                || Math.abs(previous[at + 1] - point.y) > TOLERANCE
                || Math.abs(previous[at + 2] - point.z) > TOLERANCE
                || previous[at + 3] != positions[at + 3];
        }
        if (changed) {
            System.arraycopy(positions, 0, previous, 0, count * 4);
            lastCount = count;
            lastMode = mode;
            enabled = rebuild(count, mode);
        }
        if (!enabled) return 0;
        for (int axis = 0; axis < 3; axis++) {
            MemoryUtil.memPutFloat(target + axis * 4L, low.get(axis));
            MemoryUtil.memPutFloat(target + 16 + axis * 4L, 0.5f / half.get(axis));
        }
        for (int i = 0; i < masks.length; i++) {
            for (int lane = 0; lane < 4; lane++) {
                MemoryUtil.memPutFloat(target + 32 + i * 16L + lane * 4L, (masks[i] >>> (lane * 16)) & 65535);
            }
        }
        return mode;
    }

    private boolean commonRotation(final long data, final int count) {
        rotation.set(MemoryUtil.memGetFloat(data + 16), MemoryUtil.memGetFloat(data + 20),
            MemoryUtil.memGetFloat(data + 24), MemoryUtil.memGetFloat(data + 28));
        if (Math.abs(rotation.lengthSquared() - 1) > 0.000001f) return false;
        for (int i = 1; i < count; i++) {
            final long q = data + i * 32L + 16;
            if (MemoryUtil.memGetFloat(q) != rotation.x || MemoryUtil.memGetFloat(q + 4) != rotation.y
                || MemoryUtil.memGetFloat(q + 8) != rotation.z || MemoryUtil.memGetFloat(q + 12) != rotation.w) {
                return false;
            }
        }
        return true;
    }

    private boolean rebuild(final int count, final int mode) {
        low.zero();
        high.zero();
        for (int i = 0; i < count * 4; i += 4) {
            point.set(positions[i], positions[i + 1], positions[i + 2]);
            low.min(point);
            high.max(point);
        }
        high.sub(low, half).mul(0.5f);
        if (half.get(half.maxComponent()) > 16) return false;
        low.add(half);
        half.add(1.5f, 1.5f, 1.5f);
        half.set(Math.max(6, half.x), Math.max(6, half.y), Math.max(6, half.z));
        low.sub(half);
        half.div(WIDTH, HEIGHT, WIDTH);

        int retained = 0;
        int cell = 0;
        for (int z = 0; z < WIDTH; z++) {
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) {
                    retained += fill(cell++, count, mode, low.x + (2 * x + 1) * half.x,
                        low.y + (2 * y + 1) * half.y, low.z + (2 * z + 1) * half.z);
                }
            }
        }
        return retained < count * CELLS * 0.75;
    }

    private int fill(final int cell, final int count, final int mode, final float cx, final float cy, final float cz) {
        double best = Double.NEGATIVE_INFINITY;
        double rx = 0, ry = 0, rz = 0, level = 0;
        for (int i = 0; i < count * 4; i += 4) {
            final double x = positions[i] - cx, y = positions[i + 1] - cy, z = positions[i + 2] - cz;
            final double score = positions[i + 3] - Math.sqrt(x * x + y * y + z * z);
            if (score > best) {
                best = score;
                rx = x;
                ry = y;
                rz = z;
                level = positions[i + 3];
            }
        }
        final double dx = half.x + 0.002, dy = half.y + 0.002, dz = half.z + 0.002;
        final double floor = Math.max(0, level - Math.sqrt(square(Math.abs(rx) + dx)
            + square(Math.abs(ry) + dy) + square(Math.abs(rz) + dz)) - 0.01);
        final double reference = rx * rx + ry * ry + rz * rz;
        long first = 0, second = 0;
        for (int i = 0; i < count * 4; i += 4) {
            final double x = positions[i] - cx, y = positions[i + 1] - cy, z = positions[i + 2] - cz;
            final double light = positions[i + 3];
            final double nearest = square(Math.max(0, Math.abs(x) - dx)) + square(Math.max(0, Math.abs(y) - dy))
                + square(Math.max(0, Math.abs(z) - dz));
            final double difference = x * x + y * y + z * z - reference
                - 2 * (Math.abs(x - rx) * dx + Math.abs(y - ry) * dy + Math.abs(z - rz) * dz);
            final boolean smooth = light >= floor && nearest <= square(light - floor)
                && (light > level || difference <= 0.25);
            if (!smooth && (mode != LOCAL || minimumDifference(x, rx, dx) + minimumDifference(y, ry, dy)
                + minimumDifference(z, rz, dz) > light - level + 0.01)) continue;
            if (i < 256) first |= 1L << (i / 4);
            else second |= 1L << (i / 4 - 64);
        }
        masks[2 * cell] = first;
        masks[2 * cell + 1] = second;
        return Long.bitCount(first) + Long.bitCount(second);
    }

    private static double minimumDifference(final double offset, final double reference, final double half) {
        final double edge = offset >= reference ? half : -half;
        return Math.abs(offset - edge) - Math.abs(reference - edge);
    }

    private static double square(final double value) {
        return value * value;
    }
}
