package org.valkyrienskies.mod.common.world

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.internal.world.VsiPipeline

class ServerPhysicsPauseTest {
    private var running = true
    private val pipeline = mockk<VsiPipeline> {
        every { arePhysicsRunning } answers { running }
        every { arePhysicsRunning = any() } answers { running = firstArg() }
        every { deleteResources } returns false
    }
    private val pause = ServerPhysicsPause()

    @Test fun `an integrated server resumes before the first world tick even during loading`() {
        running = false
        val integrated = ServerPhysicsPause(true)
        integrated.afterServerTick(pipeline)
        assertEquals(false, running)
        repeat(80) {
            integrated.beforeWorldTick(pipeline)
            assertEquals(true, running)
            integrated.afterServerTick(pipeline)
        }
        integrated.afterServerTick(pipeline)
        assertEquals(false, running)
        integrated.beforeWorldTick(pipeline)
        assertEquals(true, running)
        verify(exactly = 2) { pipeline.arePhysicsRunning = true }
    }

    @Test fun `cancelled server ticks pause once and resume before the next world tick`() {
        pause.beforeWorldTick(pipeline)
        pause.afterServerTick(pipeline)
        assertEquals(true, running)
        repeat(5) { pause.afterServerTick(pipeline) }
        assertEquals(false, running)
        pause.beforeWorldTick(pipeline)
        assertEquals(true, running)
        pause.afterServerTick(pipeline)
        verify(exactly = 1) { pipeline.arePhysicsRunning = false }
        verify(exactly = 1) { pipeline.arePhysicsRunning = true }
    }

    @Test fun `an existing pause and resource cleanup stay under their original control`() {
        running = false
        pause.afterServerTick(pipeline)
        pause.beforeWorldTick(pipeline)
        assertEquals(false, running)
        pause.afterServerTick(pipeline)
        running = true
        every { pipeline.deleteResources } returns true
        pause.afterServerTick(pipeline)
        assertEquals(true, running)
        verify(exactly = 0) { pipeline.arePhysicsRunning = any() }
    }
}
