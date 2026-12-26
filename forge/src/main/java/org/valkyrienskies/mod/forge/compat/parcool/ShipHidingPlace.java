package org.valkyrienskies.mod.forge.compat.parcool;

import java.util.function.Supplier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.util.VectorConversionsMCKt;

public record ShipHidingPlace(Ship ship, Matrix4dc initialWorldToShip) {
    public ShipHidingPlace(final Ship ship) {
        this(ship, ship.getWorldToShip());
    }

    public Vec3 follow(final Vec3 point) {
        final Vector3d local = initialWorldToShip.transformPosition(VectorConversionsMCKt.toJOML(point));
        return VectorConversionsMCKt.toMinecraft(ship.getShipToWorld().transformPosition(local));
    }

    public Supplier<Vec3> follow(final Supplier<Vec3> position) {
        return () -> {
            final Vec3 point = position.get();
            return point == null ? null : follow(point);
        };
    }
}
