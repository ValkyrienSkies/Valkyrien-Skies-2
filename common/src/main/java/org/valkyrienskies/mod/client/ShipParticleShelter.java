package org.valkyrienskies.mod.client;

import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.config.VSGameConfig;

public final class ShipParticleShelter {
    private ShipParticleShelter() {}

    private static final int MEMO_TICKS = 20;
    private static final Long2ObjectOpenHashMap<Long2FloatOpenHashMap[]> MEMO = new Long2ObjectOpenHashMap<>();
    private static WeakReference<ClientLevel> memoLevel = new WeakReference<>(null);
    private static final Vector3d ALONG = new Vector3d();
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static int ticks, reads;

    public static void tick() {
        reads = 0;
        if (++ticks % MEMO_TICKS == 0) {
            MEMO.clear();
        }
    }

    private static Long2FloatOpenHashMap[] memo(final ClientLevel level, final long shipId) {
        if (memoLevel.get() != level) {
            MEMO.clear();
            memoLevel = new WeakReference<>(level);
        }
        return MEMO.computeIfAbsent(shipId, id -> new Long2FloatOpenHashMap[27]);
    }

    public static float at(final ClientLevel level, final ClientShip ship, final Matrix4dc toShip, final Vector3dc local,
        final Vector3dc velocity, final double x, final double y, final double z) {
        final var performance = VSGameConfig.CLIENT.getPerformance();
        final int reach = performance.getParticleShelterReach();
        final AABBic box = ship.getShipAABB();
        if (reach == 0 || box == null) {
            return 0f;
        }
        final double far = performance.getMaxParticleShelterDistance();
        if (Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z) > far * far) {
            return 0f;
        }
        final int vx = Mth.floor(local.x()), vy = Mth.floor(local.y()), vz = Mth.floor(local.z());
        if (vx < box.minX() - reach || vy < box.minY() - reach || vz < box.minZ() - reach
            || vx >= box.maxX() + reach || vy >= box.maxY() + reach || vz >= box.maxZ() + reach) {
            return 0f;
        }
        final Vector3d along = toShip.transformDirection(ALONG.set(velocity));
        final double edge = along.length() * 0.38;
        final int dx = along.x > edge ? 1 : along.x < -edge ? -1 : 0;
        final int dy = along.y > edge ? 1 : along.y < -edge ? -1 : 0;
        final int dz = along.z > edge ? 1 : along.z < -edge ? -1 : 0;
        final int direction = (dx + 1) * 9 + (dy + 1) * 3 + dz + 1;
        final Long2FloatOpenHashMap[] memos = memo(level, ship.getId());
        Long2FloatOpenHashMap memo = memos[direction];
        if (memo == null) {
            memo = memos[direction] = new Long2FloatOpenHashMap();
            memo.defaultReturnValue(-1f);
        }
        final long key = BlockPos.asLong(vx, vy, vz);
        final double step = Math.sqrt(dx * dx + dy * dy + dz * dz);
        float cells = memo.get(key);
        if (cells < 0f) {
            if (reads + reach + 1 > performance.getMaxParticleShelterReadsPerTick()) {
                return 0f;
            }
            cells = Float.MAX_VALUE;
            if (blocks(level, vx - dx, vy - dy, vz - dz)) {
                cells = 0f;
            } else {
                for (int k = 1; k * step <= reach; k++) {
                    if (blocks(level, vx + k * dx, vy + k * dy, vz + k * dz)) {
                        cells = (float) (k * step);
                        break;
                    }
                }
            }
            memo.put(key, cells);
        }
        if (cells == 0f) {
            return 1f;
        }
        if (cells == Float.MAX_VALUE) {
            return 0f;
        }
        final double distance = cells - ((local.x() - vx - 0.5) * dx + (local.y() - vy - 0.5) * dy + (local.z() - vz - 0.5) * dz) / step;
        return (float) Math.min(1.0, Math.exp((1 - distance) / reach));
    }

    private static boolean blocks(final ClientLevel level, final int x, final int y, final int z) {
        reads++;
        return level.getBlockState(POS.set(x, y, z)).blocksMotion();
    }
}
