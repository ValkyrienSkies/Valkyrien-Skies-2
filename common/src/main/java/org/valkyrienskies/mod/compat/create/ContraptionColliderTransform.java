package org.valkyrienskies.mod.compat.create;

import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toJOML;
import static org.valkyrienskies.mod.common.util.VectorConversionsMCKt.toMinecraft;

import java.util.function.UnaryOperator;
import javax.annotation.Nullable;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3ic;
import org.valkyrienskies.core.api.ships.Ship;

/** Create rotates local block corners about (0.5, 0.5, 0.5). */
public final class ContraptionColliderTransform {
    public static final double MAX_MOVEMENT = 20.0;
    private static final double MIN_WALKABLE_NORMAL_Y = Math.cos(Math.toRadians(45.01));

    private ContraptionColliderTransform() { }

    public static Vec3 collide(final Vec3 motion, @Nullable final Ship contraptionShip,
        @Nullable final Ship entityShip, final UnaryOperator<Vec3> resolve) {
        final Vec3 movement = transformMotion(motion, contraptionShip, entityShip);
        if (!(movement.lengthSqr() < MAX_MOVEMENT * MAX_MOVEMENT)) return Vec3.ZERO;
        return transformMotion(resolve.apply(movement), entityShip, contraptionShip);
    }

    public static Vec3 playerResponse(final Vec3 correction) {
        if (correction.y <= 1.0e-7 || correction.y < correction.length() * MIN_WALKABLE_NORMAL_Y) {
            return correction;
        }
        return new Vec3(0.0, correction.lengthSqr() / correction.y, 0.0);
    }

    public static Vec3 playerPlatformMotion(final Vec3 motion, final Ship ship) {
        if (motion.y == 0.0) return motion;
        final Vector3d up = ship.getWorldToShip().transformDirection(new Vector3d(0.0, 1.0, 0.0));
        if (up.y < up.length() * MIN_WALKABLE_NORMAL_Y) return motion;
        final double rise = motion.y / up.y;
        return new Vec3(motion.x - rise * up.x, 0.0, motion.z - rise * up.z);
    }

    private static Vec3 transformMotion(final Vec3 motion, @Nullable final Ship from, @Nullable final Ship to) {
        if (from == to) return motion;
        final Vector3d direction = toJOML(motion);
        if (from != null) from.getShipToWorld().transformDirection(direction);
        if (to != null) to.getWorldToShip().transformDirection(direction);
        return toMinecraft(direction);
    }

    public static Vector3d pivot(Vector3dc anchor) {
        return new Vector3d(anchor).add(0.5, 0.5, 0.5);
    }

    /** VS-Core already shifts centered native voxels by half a block. */
    public static Vector3d voxelOffset() {
        return new Vector3d(-0.5, -0.5, -0.5);
    }

    public static Vector3d boxLengths(Vector3ic min, Vector3ic max) {
        return new Vector3d(max.x() - min.x() + 1.0, max.y() - min.y() + 1.0, max.z() - min.z() + 1.0);
    }
}
