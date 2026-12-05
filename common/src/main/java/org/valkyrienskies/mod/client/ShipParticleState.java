package org.valkyrienskies.mod.client;

import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;

public final class ShipParticleState {
    public final long shipId;

    public ShipPhysicalPiece piece;

    public final Vector3d offset = new Vector3d();
    public final Vector3d lastOffset = new Vector3d();

    public final Vector3d velocity = new Vector3d();
    public final Vector3d air = new Vector3d();

    public double lxo, lyo, lzo, lx, ly, lz, hx, hy, hz, sx, sy, sz;

    public double driftX, driftZ;

    public boolean landed;

    public double x, y, z, xo, yo, zo;

    public ShipParticleState(final ClientShip ship, final ShipPhysicalPiece piece) {
        this.shipId = ship.getId();
        this.piece = piece;
    }
}
