package org.valkyrienskies.mod.common.render.batched;

import org.joml.Matrix4dc;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import org.joml.primitives.AABBdc;

/**
 * A ship the batched renderer draws: a loaded ship ({@link ShipRenderObject}) or a render-only copy of a ship beyond
 * the load distance ({@link DistantShipRenderObject}). The pose getters describe the ship for the current frame.
 */
interface BatchedShipDrawable extends AutoCloseable {

    ShipMesh getMesh();

    boolean isEmpty();

    Vector3dc renderPosition();

    Quaterniondc renderRotation();

    Vector3dc renderScaling();

    Vector3dc renderPositionInModel();

    Matrix4dc renderShipToWorld();

    AABBdc renderWorldAABB();

    @Override
    void close();
}
