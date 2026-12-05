package org.valkyrienskies.mod.client;

import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.config.VSGameConfig;

public final class ShipParticleCarry {
    private ShipParticleCarry() {}

    public static Level level;
    public static Thread thread;
    public static ShipParticleState state;
    public static ClientShip ship;
    public static Matrix4dc toShip;
    public static Matrix4dc toWorld;

    public static ClientShip colliding;
    public static boolean inShipyard;

    private static final Vector3d POINT = new Vector3d();
    private static final Vector3d LOCAL = new Vector3d();

    public static boolean active(final Object level) {
        return level == ShipParticleCarry.level && Thread.currentThread() == thread;
    }

    public static boolean collidesWithShips(final AABB box) {
        final double maxDist = VSGameConfig.CLIENT.getPerformance().getMaxParticleShipCollisionDistance();
        final Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        return maxDist > 0.0 && camera != null && box.getCenter().distanceToSqr(camera.getPosition()) <= maxDist * maxDist;
    }

    public static Vector3dc offset() {
        return state.offset;
    }

    public static AABB place(final AABB box) {
        final Vector3dc offset = state.offset;
        return box.move(offset.x(), offset.y(), offset.z());
    }

    public static boolean nearHull(final AABB box) {
        final AABBic hull = ship.getShipAABB();
        return hull != null && box.maxX > hull.minX() - 1 && box.minX < hull.maxX() + 1 && box.maxY > hull.minY() - 1
            && box.minY < hull.maxY() + 1 && box.maxZ > hull.minZ() - 1 && box.minZ < hull.maxZ() + 1;
    }

    public static <T> T at(final BlockPos pos, final BiFunction<Level, BlockPos, T> get, final Predicate<T> empty) {
        final Level world = level;
        level = null;
        try {
            final Vector3d p = POINT.set(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5).add(state.offset);
            final Vector3d local = toShip.transformPosition(p, LOCAL);
            final BlockPos onHull = BlockPos.containing(local.x, local.y, local.z);
            final AABBic hull = ship.getShipAABB();
            final T onShip = hull != null && onHull.getX() >= hull.minX() - 1 && onHull.getX() <= hull.maxX() && onHull.getY() >= hull.minY() - 1
                && onHull.getY() <= hull.maxY() && onHull.getZ() >= hull.minZ() - 1 && onHull.getZ() <= hull.maxZ() ? get.apply(world, onHull) : null;
            return onShip == null || empty.test(onShip) ? get.apply(world, BlockPos.containing(p.x, p.y, p.z)) : onShip;
        } finally {
            level = world;
        }
    }
}
