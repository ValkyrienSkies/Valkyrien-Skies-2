package org.valkyrienskies.mod.common.util

import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.world.properties.DimensionId

internal class SplitQueue {
    private val pending = HashMap<DimensionId, MutableMap<ShipId, Int>>()

    fun queue(dimension: DimensionId, shipId: ShipId, graceTicks: Int) {
        pending.getOrPut(dimension) { HashMap() }[shipId] = graceTicks
    }

    fun tick(dimension: DimensionId): List<ShipId> {
        val ships = pending[dimension] ?: return emptyList()
        val ready = ArrayList<ShipId>()
        val entries = ships.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            if (entry.value <= 0) {
                ready.add(entry.key)
                entries.remove()
            } else {
                entry.setValue(entry.value - 1)
            }
        }
        if (ships.isEmpty()) pending.remove(dimension)
        return ready
    }
}
