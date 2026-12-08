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

    public final Vector3d onShip = new Vector3d();
    public final Vector3d onShipOld = new Vector3d();
    public final Vector3d spawnOnShip = new Vector3d();
    public final Vector3d tickStart = new Vector3d();

    public double windDriftX, windDriftZ;

    public boolean landed;

    public final Vector3d savedPos = new Vector3d();
    public final Vector3d savedOld = new Vector3d();

    public ShipParticleState(final ClientShip ship, final ShipPhysicalPiece piece) {
        this.shipId = ship.getId();
        this.piece = piece;
    }
}
