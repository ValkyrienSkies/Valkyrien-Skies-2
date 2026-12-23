package org.valkyrienskies.mod.common.util

import org.joml.primitives.AABBi
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.world.properties.DimensionId

internal class SplitQueue {
    private class Pending(var ticks: Int, var assemblyBounds: AABBic?)
    private val pending = HashMap<DimensionId, MutableMap<ShipId, Pending>>()

    fun queue(dimension: DimensionId, shipId: ShipId, graceTicks: Int, assemblyBounds: AABBic? = null) {
        val ships = pending.getOrPut(dimension) { HashMap() }
        val request = ships.getOrPut(shipId) { Pending(0, null) }
        request.ticks = graceTicks
        request.assemblyBounds = assemblyBounds?.let { AABBi(it) }
    }

    fun tick(dimension: DimensionId): Map<ShipId, AABBic?> {
        val ships = pending[dimension] ?: return emptyMap()
        val ready = HashMap<ShipId, AABBic?>()
        val entries = ships.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            if (entry.value.ticks <= 0) {
                ready[entry.key] = entry.value.assemblyBounds
                entries.remove()
            } else {
                entry.value.ticks--
            }
        }
        if (ships.isEmpty()) pending.remove(dimension)
        return ready
    }
}
