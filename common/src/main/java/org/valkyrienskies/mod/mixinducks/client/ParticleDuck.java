package org.valkyrienskies.mod.mixinducks.client;

import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece;

public interface ParticleDuck {

    void vs$carry(ClientShip ship, ShipPhysicalPiece piece);

    void vs$onAdded();

    boolean vs$carried();

    void vs$tickStart();

    void vs$tickEnd();

    void vs$drawStart(float partialTick);

    void vs$drawEnd();

}
