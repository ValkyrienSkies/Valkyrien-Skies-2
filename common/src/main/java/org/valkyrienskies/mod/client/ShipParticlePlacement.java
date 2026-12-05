package org.valkyrienskies.mod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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

    private static final class ShipTick {
        ClientShip loaded;
        List<ShipPhysicalPiece> pieces;
        FluidTopologyClientCache.CachedSnapshot topology;
        Long2FloatOpenHashMap[] shelter;
    }

    private static final Long2ObjectOpenHashMap<ShipTick> TICKS = new Long2ObjectOpenHashMap<>();

    public static void forgetTicks() {
        TICKS.clear();
        ShipParticleShelter.tick();
    }

    private static ShipTick tick(final ClientLevel level, final ClientShip ship) {
        ShipTick tick = TICKS.get(ship.getId());
        if (tick == null) {
            final var world = VSGameUtilsKt.getShipObjectWorld(level);
            tick = new ShipTick();
            tick.loaded = world.getLoadedShips().getById(ship.getId());
            tick.pieces = VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId());
            tick.topology = FluidTopologyClientCache.get(world, ship.getId());
            tick.shelter = ShipParticleShelter.memo(level, ship.getId());
            TICKS.put(ship.getId(), tick);
        }
        return tick;
    }

    public static boolean loaded(final ClientLevel level, final ClientShip ship) {
        return tick(level, ship).loaded == ship;
    }

    /** The piece holding spawn point [home], else the one keeping hull point [lx, ly, lz] nearest [x, y, z]; null if whole. */
    public static ShipPhysicalPiece pieceAt(final ClientLevel level, final ClientShip ship, final Vector3dc home,
        final double lx, final double ly, final double lz, final double x, final double y, final double z) {
        return pieceAt(tick(level, ship).pieces, home, lx, ly, lz, x, y, z);
    }

    public static ShipPhysicalPiece pieceAt(final List<ShipPhysicalPiece> pieces, final Vector3dc home,
        final double lx, final double ly, final double lz, final double x, final double y, final double z) {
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

    private static final Long2ObjectOpenHashMap<List<ShipPhysicalPiece>> DRAWN = new Long2ObjectOpenHashMap<>();

    public static void forgetDrawn() {
        DRAWN.clear();
    }

    public static List<ShipPhysicalPiece> drawnPieces(final ClientLevel level, final ClientShip ship) {
        List<ShipPhysicalPiece> pieces = DRAWN.get(ship.getId());
        if (pieces == null) {
            pieces = VSGameUtilsKt.getAllShips(level).getSplitPieces(ship.getId());
            DRAWN.put(ship.getId(), pieces);
        }
        return pieces;
    }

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
        return 1.0 - ShipParticleShelter.at(level, ship, tick(level, ship).shelter, toShip, local, velocity, x, y, z);
    }

    private static boolean heldAir(final ClientLevel level, final ClientShip ship, final Vector3dc local) {
        final var topology = tick(level, ship).topology;
        if (topology == null) {
            return false;
        }
        // By whole voxel, as particles can spawn inside their block's shape
        final var voxel = topology.get(Mth.floor(local.x()), Mth.floor(local.y()), Mth.floor(local.z()));
        return voxel != null && (voxel.getSealedInterior() || voxel.getOpenContainer() && !voxel.getOpenContainerBoundary());
    }
}
