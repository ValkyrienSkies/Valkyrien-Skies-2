package org.valkyrienskies.mod.common.entity

import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.internal.physics.PhysicsEntityData
import org.valkyrienskies.core.internal.physics.PhysicsEntityServer
import org.valkyrienskies.core.internal.world.VsiServerShipWorld

internal class PhysicsEntityRegistration {
    private var owner: VsiServerShipWorld? = null
    var body: PhysicsEntityServer? = null
        private set

    fun attach(world: VsiServerShipWorld, dimension: DimensionId, data: PhysicsEntityData): PhysicsEntityData {
        val current = body
        val loaded = world.retrieveLoadedPhysicsEntities()
        if (owner === world && current != null && current.dimensionId == dimension && loaded[current.id] === current) {
            return data
        }
        detach()

        fun occupied(id: ShipId) = id in loaded || world.allBodies.contains(id) ||
            world.dimensionToGroundBodyIdImmutable.containsValue(id)

        var id = data.shipId
        while (occupied(id)) id = world.allocateShipId(dimension)
        val assigned = if (id == data.shipId) data else data.copyPhysicsEntityDataWithNewId(id)
        body = world.createPhysicsEntity(assigned, dimension)
        owner = world
        return assigned
    }

    fun detach() {
        val world = owner ?: return
        val current = checkNotNull(body)
        if (world.retrieveLoadedPhysicsEntities()[current.id] === current) world.deletePhysicsEntity(current.id)
        body = null
        owner = null
    }
}
