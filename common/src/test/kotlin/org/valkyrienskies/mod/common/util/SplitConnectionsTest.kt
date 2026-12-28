package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.random.Random

class SplitConnectionsTest {
    private val handler = SplitHandler(false, false)
    private val engine = BlockPos(5, 7, 8)
    private val shaft = engine.above(2)
    private val link = mapOf(engine to listOf(shaft), shaft to listOf(engine))

    @Test
    fun gapRemainsEmptyAndDoesNotConnectAdjacentBlocks() {
        val machine = setOf(engine.below(), engine, shaft, shaft.east())
        val besideGap = engine.above().west()
        val parts = handler.connectedComponents(machine + besideGap, link)
        assertEquals(setOf(machine, setOf(besideGap)), parts.toSet())
    }

    @Test
    fun separatedBlocksStillSplitWithoutALink() {
        val parts = handler.connectedComponents(setOf(engine, shaft), emptyMap())
        assertEquals(setOf(setOf(engine), setOf(shaft)), parts.toSet())
    }

    @Test
    fun missingEndpointIsNeverAddedToTheHull() {
        val parts = handler.connectedComponents(setOf(engine), link)
        assertEquals(listOf(setOf(engine)), parts)
    }

    @Test
    fun enginesCanShareAShaft() {
        val second = shaft.above(2)
        val links = link + mapOf(shaft to listOf(engine, second), second to listOf(shaft))
        val machine = setOf(engine, shaft, second)
        assertEquals(listOf(machine), handler.connectedComponents(machine, links))
    }

    @Test
    fun spanScanMatchesFaceConnectivityAcrossWordAndRowBoundaries() {
        val random = Random(1551)
        repeat(250) {
            val width = listOf(1, 2, 5, 62, 63, 64, 65, 141).random(random)
            val depth = random.nextInt(1, 7)
            val height = random.nextInt(1, 5)
            val occupied = random.nextDouble()
            val grid = ShipConnectivity(width, height, depth)
            val blocks = HashSet<BlockPos>()
            for (y in 0 until height) for (z in 0 until depth) for (x in 0 until width) {
                if (random.nextDouble() < occupied) {
                    grid.add(x, y, z)
                    blocks.add(BlockPos(x, y, z))
                }
            }
            assertEquals(handler.connectedComponents(blocks, emptyMap()).size <= 1, grid.isFaceConnected())
        }
    }

    @Test
    fun alternatingDecksConnectOnlyThroughTheirBridges() {
        fun connected(bridge: Boolean): Boolean {
            val grid = ShipConnectivity(252, 31, 77)
            for (y in 0..30 step 2) for (z in 0..76) for (x in 0..251) grid.add(x, y, z)
            for (y in 1..29 step 2) if (bridge || y != 15) grid.add(if (y % 4 == 1) 0 else 251, y, 76)
            return grid.isFaceConnected()
        }
        assertEquals(false, connected(false))
        assertEquals(true, connected(true))
    }
}
