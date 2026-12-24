package org.valkyrienskies.mod.common.util

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.joml.Quaterniond
import org.joml.Vector3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.bodies.PhysVsBody
import org.valkyrienskies.core.internal.joints.VSFixedJoint
import org.valkyrienskies.core.internal.joints.VSJoint
import org.valkyrienskies.core.internal.joints.VSJointPose
import org.valkyrienskies.core.internal.world.VsiPhysLevel

class GameToPhysicsJointBatchTest {
    private val adapter = GameToPhysicsAdapter()
    private val bodies = mutableSetOf<Long>()
    private val inserted = mutableMapOf<Int, VSJoint>()
    private val physics = mockk<VsiPhysLevel>(relaxed = true)
    private val body = mockk<PhysVsBody>()

    init {
        every { physics.getBodyById(any()) } answers { if (firstArg<Long>() in bodies) body else null }
        every { physics.addJoint(any()) } answers {
            val id = inserted.size
            inserted[id] = firstArg()
            id
        }
        every { physics.getJointsByShipIds() } returns emptyMap()
        every { physics.getAllJoints() } answers { inserted }
        every { physics.getAllPhysShips() } returns emptySet()
    }

    private fun joint(a: Long?, b: Long?): VSJoint {
        val pose = VSJointPose(Vector3d(), Quaterniond())
        return VSFixedJoint(a, pose, b, pose)
    }

    private fun tick() = adapter.physTick(physics, 1.0 / 60.0)

    @Test
    fun waitsForEveryBodyAndPublishesTheWholeChainOnceAfterTheSnapshot() {
        val joints = (1L..9L).associate { it.toInt() + 160 to joint(it, it + 1) }
        val pending = adapter.addJointsWhenReady(joints)
        val indexed = pending.thenApply { ids -> ids.mapValues { adapter.getJointById(it.value) } }
        bodies.addAll(1L..9L)
        repeat(4) { tick() }
        assertFalse(pending.isDone)
        verify(exactly = 0) { physics.addJoint(any()) }

        bodies.add(10L)
        repeat(4) { tick() }
        assertEquals((0..8).toSet(), pending.getNow(null).values.toSet())
        assertEquals(joints, indexed.getNow(null))
        verify(exactly = 9) { physics.addJoint(any()) }
    }

    @Test
    fun independentPastesCanReuseOldIdsAndWaitForDifferentBodies() {
        val first = joint(1L, 2L)
        val second = joint(3L, 4L)
        val waiting = adapter.addJointsWhenReady(mapOf(42 to first))
        val ready = adapter.addJointsWhenReady(mapOf(42 to second))
        bodies.addAll(listOf(2L, 3L, 4L))
        tick()
        assertFalse(waiting.isDone)
        assertSame(second, adapter.getJointById(ready.getNow(null).getValue(42)))
        bodies.add(1L)
        tick()
        assertSame(first, adapter.getJointById(waiting.getNow(null).getValue(42)))
        verify(exactly = 2) { physics.addJoint(any()) }
    }

    @Test
    fun rejectedIdsAreOmittedAndDoNotResubmitValidSiblings() {
        val invalid = joint(5L, 5L)
        every { physics.addJoint(invalid) } returns -1
        val pending = adapter.addJointsWhenReady(mapOf(7 to invalid, 9 to joint(null, 5L)))
        bodies.add(5L)
        repeat(3) { tick() }
        assertEquals(mapOf(9 to 0), pending.getNow(null))
        verify(exactly = 2) { physics.addJoint(any()) }
    }

    @Test
    fun cancelledDuringInsertionRemovesTheCreatedJoint() {
        val pending = adapter.addJointsWhenReady(mapOf(0 to joint(null, 8L)))
        bodies.add(8L)
        every { physics.addJoint(any()) } answers {
            pending.cancel(false)
            45
        }
        tick()
        tick()
        verify(exactly = 1) { physics.removeJoint(45) }
    }

    @Test
    fun cancelledPasteCannotInsertIntoALaterWorldWithTheSameBodyIds() {
        val pending = adapter.addJointsWhenReady(mapOf(5 to joint(1L, 2L)))
        tick()
        assertTrue(pending.cancel(false))
        bodies.addAll(listOf(1L, 2L))
        tick()
        verify(exactly = 0) { physics.addJoint(any()) }
        assertTrue(adapter.addJointsWhenReady(emptyMap()).getNow(null).isEmpty())
    }
}
