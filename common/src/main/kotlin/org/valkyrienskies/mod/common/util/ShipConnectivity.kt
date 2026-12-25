package org.valkyrienskies.mod.common.util

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue
import java.util.BitSet

private const val MAX_SCAN_CELLS = 32 * 1024 * 1024

internal fun List<ShipBlockSection>.areFaceConnected(): Boolean {
    if (isEmpty()) return true
    val minX = minOf { it.x }
    val minY = minOf { it.y }
    val minZ = minOf { it.z }
    val width = maxOf { it.x } - minX + 16
    val height = maxOf { it.y } - minY + 16
    val depth = maxOf { it.z } - minZ + 16
    val cells = (width + 2L) * (height + 2L) * (depth + 2L)
    if (cells > MAX_SCAN_CELLS || cells > size * 65536L) return false

    val grid = ShipConnectivity(width, height, depth)
    forEachBlock(includeLight = false) { x, y, z -> grid.add(x - minX, y - minY, z - minZ) }
    return grid.isFaceConnected()
}

internal class ShipConnectivity(width: Int, height: Int, depth: Int) {
    private val row = width + 2
    private val layer = row * (depth + 2)
    private val remaining = BitSet(layer * (height + 2))
    private val spans = IntArrayFIFOQueue()

    fun add(x: Int, y: Int, z: Int) {
        remaining.set((y + 1) * layer + (z + 1) * row + x + 1)
    }

    fun isFaceConnected(): Boolean {
        val first = remaining.nextSetBit(0)
        if (first < 0) return true
        takeSpan(first)
        while (!spans.isEmpty) {
            val start = spans.dequeueInt()
            val end = spans.dequeueInt()
            visitRow(start - row, end - row)
            visitRow(start + row, end + row)
            visitRow(start - layer, end - layer)
            visitRow(start + layer, end + layer)
        }
        return remaining.isEmpty
    }

    private fun visitRow(start: Int, end: Int) {
        var next = remaining.nextSetBit(start)
        while (next in 0 until end) {
            val after = takeSpan(next)
            if (after >= end) return
            next = remaining.nextSetBit(after)
        }
    }

    private fun takeSpan(index: Int): Int {
        val start = remaining.previousClearBit(index) + 1
        val end = remaining.nextClearBit(index)
        remaining.clear(start, end)
        spans.enqueue(start)
        spans.enqueue(end)
        return end
    }
}
