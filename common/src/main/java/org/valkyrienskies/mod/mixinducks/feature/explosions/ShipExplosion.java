package org.valkyrienskies.mod.mixinducks.feature.explosions;

import org.valkyrienskies.mod.common.world.ExplosionBlockLookup;

public interface ShipExplosion {
    ExplosionBlockLookup vs$explosionBlocks();

    void vs$applyBlastForce();
}
