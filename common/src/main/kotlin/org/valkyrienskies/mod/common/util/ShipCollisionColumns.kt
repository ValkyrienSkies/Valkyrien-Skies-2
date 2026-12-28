package org.valkyrienskies.mod.common.util

import net.minecraft.world.phys.shapes.Shapes
import org.joml.primitives.AABBd

internal class ShipCollisionColumns : Shapes.DoubleLineConsumer {
    private data class Footprint(val minX: Double, val minZ: Double, val maxX: Double, val maxZ: Double)

    private val columns = HashMap<Footprint, AABBd>()
    val boxes = ArrayList<AABBd>()

    override fun consume(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double) {
        val key = Footprint(minX, minZ, maxX, maxZ)
        val column = columns[key]
        if (column != null && minY <= column.maxY && maxY >= column.minY) {
            column.minY = minOf(column.minY, minY)
            column.maxY = maxOf(column.maxY, maxY)
        } else {
            val box = AABBd(minX, minY, minZ, maxX, maxY, maxZ)
            boxes.add(box)
            columns[key] = box
        }
    }
}
