package org.valkyrienskies.mod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import java.util.List;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;
import org.valkyrienskies.mod.common.ShipEffectLocations;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.fluid.FluidTopologyClientCache;

public final class ShipParticlePlacement {
    private ShipParticlePlacement() {}

    public static ShipPhysicalPiece piece(List<ShipPhysicalPiece> pieces, double x, double y, double z) {
        return ShipEffectLocations.point(pieces, x, y, z, Minecraft.getInstance().gameRenderer.getMainCamera().getPosition());
    }

    public static Vector3d upright(Matrix4dc frame, Vector3d v) {
        final var turn = frame.getNormalizedRotation(new Quaterniond());
        final var up = turn.transform(new Vector3d(0, 1, 0));
        return new Quaterniond().rotationTo(up.x, up.y, up.z, 0, 1, 0).mul(turn).transform(v);
    }

    /** The piece holding spawn point [home], else the one keeping hull point [lx, ly, lz] nearest [x, y, z]; null if whole. */
    public static ShipPhysicalPiece pieceAt(final ClientLevel level, final ClientShip ship, final Vector3dc home,
        final double lx, final double ly, final double lz, final double x, final double y, final double z) {
        final List<ShipPhysicalPiece> pieces = VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId());
        if (pieces.isEmpty()) {
            return null;
        }
        final ShipPhysicalPiece holding = piece(pieces, home.x(), home.y(), home.z());
        if (holding != null) {
            return holding;
        }
        ShipPhysicalPiece nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (final ShipPhysicalPiece piece : pieces) {
            final double d = piece.getShipToWorld().transformPosition(AT.set(lx, ly, lz)).distanceSquared(x, y, z);
            if (d < best) {
                best = d;
                nearest = piece;
            }
        }
        return nearest;
    }

    private static final Vector3d AT = new Vector3d();

    public static Vector3d velocity(final ClientShip ship, final ShipPhysicalPiece piece, final Vector3dc local, final Vector3d dest) {
        // Blocks per tick: v + ω × r; a piece's frame only turns it
        ship.getShipToWorld().transformPosition(dest.set(local)).sub(ship.getTransform().getPositionInWorld())
            .cross(ship.getAngularVelocity()).negate().add(ship.getVelocity()).mul(0.05);
        if (piece != null) {
            piece.getShipToWorld().transformDirection(ship.getWorldToShip().transformDirection(dest));
        }
        return dest;
    }

    public static ClientShip shipUnder(final ClientLevel level, final ClientShip except, final double x, final double y,
        final double z) {
        for (final Ship ship : VSGameUtilsKt.getShipsIntersecting(level, new AABB(x - 0.1, y - 0.2, z - 0.1, x + 0.1, y + 0.1, z + 0.1))) {
            if (ship == except || !(ship instanceof final ClientShip found)) {
                continue;
            }
            final Vector3d below = ship.getWorldToShip().transformPosition(new Vector3d(x, y - 0.1, z));
            final BlockPos pos = BlockPos.containing(below.x, below.y, below.z);
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) {
                return found;
            }
        }
        return null;
    }

    public static double openAir(final ClientLevel level, final ClientShip ship, final Matrix4dc toShip, final Vector3dc local,
        final Vector3dc velocity, final double x, final double y, final double z) {
        if (!(velocity.lengthSquared() >= 1e-8) || heldAir(level, ship, local)) {
            return 0.0;
        }
        return 1.0 - ShipParticleShelter.at(level, ship, toShip, local, velocity, x, y, z);
    }

    private static boolean heldAir(final ClientLevel level, final ClientShip ship, final Vector3dc local) {
        final var topology = FluidTopologyClientCache.get(VSGameUtilsKt.getShipObjectWorld(level), ship.getId());
        if (topology == null) {
            return false;
        }
        // By whole voxel, as particles can spawn inside their block's shape
        final var voxel = topology.get(Mth.floor(local.x()), Mth.floor(local.y()), Mth.floor(local.z()));
        return voxel != null && (voxel.getSealedInterior() || voxel.getOpenContainer() && !voxel.getOpenContainerBoundary());
    }
}
