package org.valkyrienskies.mod.common.util

import org.joml.primitives.AABBi
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.world.properties.DimensionId
import java.util.function.Consumer

internal class SplitQueue {
    class Pending(var ticks: Int, var assemblyBounds: AABBic?, var after: Consumer<ServerShip>? = null)
    private val pending = HashMap<DimensionId, MutableMap<ShipId, Pending>>()

    fun queue(dimension: DimensionId, shipId: ShipId, graceTicks: Int, assemblyBounds: AABBic? = null,
        after: Consumer<ServerShip>? = null) {
        val ships = pending.getOrPut(dimension) { HashMap() }
        val request = ships.getOrPut(shipId) { Pending(0, null) }
        if (request.after == null) request.after = after
        request.ticks = if (request.after == null) graceTicks else 0
        request.assemblyBounds = assemblyBounds?.let { AABBi(it) }
    }

    fun tick(dimension: DimensionId): Map<ShipId, Pending> {
        val ships = pending[dimension] ?: return emptyMap()
        val ready = HashMap<ShipId, Pending>()
        val entries = ships.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            if (entry.value.ticks <= 0) {
                ready[entry.key] = entry.value
                entries.remove()
            } else {
                entry.value.ticks--
            }
        }
        if (ships.isEmpty()) pending.remove(dimension)
        return ready
    }
}
