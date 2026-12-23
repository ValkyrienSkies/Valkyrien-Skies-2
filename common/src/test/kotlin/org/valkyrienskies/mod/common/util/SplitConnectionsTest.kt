package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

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
}
