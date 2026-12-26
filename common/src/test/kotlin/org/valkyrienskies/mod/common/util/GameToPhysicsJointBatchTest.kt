package org.valkyrienskies.mod.common.util

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.joml.Quaterniond
import org.joml.Vector3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.bodies.PhysVsBody
import org.valkyrienskies.core.api.ships.PhysShip
import org.valkyrienskies.core.internal.joints.VSFixedJoint
import org.valkyrienskies.core.internal.joints.VSJoint
import org.valkyrienskies.core.internal.joints.VSJointPose
import org.valkyrienskies.core.internal.world.VsiPhysLevel
import org.valkyrienskies.mod.common.schematic.VdexWrapper.PendingPaste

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
    fun frozenUpdatesApplyStructuralChangesButOnlyTheLastCompletedTickOfForces() {
        val ship = mockk<PhysShip>(relaxed = true)
        every { physics.getShipById(3L) } returns ship
        val id: Long? = 5L
        var added = -1
        adapter.addJoint(joint(3L, null)) { added = it }
        adapter.disableCollisionBetween(3L, id)
        adapter.enableCollisionBetween(3L, id)
        adapter.setStatic(3L, true)
        repeat(100) { i ->
            val v = Vector3d(i.toDouble())
            adapter.applyWorldForce(3L, v, v)
            adapter.applyWorldTorque(3L, v)
            adapter.applyBodyForce(3L, v, v)
            adapter.applyBodyTorque(3L, v)
            adapter.applyModelForce(3L, v, v)
            adapter.applyModelTorque(3L, v)
            adapter.applyWorldForceToBodyPos(3L, v, v)
            adapter.applyWorldForceToModelPos(3L, v, v)
            adapter.finishGameTick(true)
            adapter.applyChanges(physics, frozen = true)
        }
        assertEquals(0, added)
        assertEquals(1, inserted.size)
        verifyOrder {
            ship.isStatic = true
            physics.disableCollisionBetween(3L, id)
            physics.enableCollisionBetween(3L, id)
        }
        verify(exactly = 0) { ship.applyWorldTorque(any()) }
        adapter.applyWorldTorque(3L, Vector3d(-1.0))
        repeat(2) { tick() }
        val last = Vector3d(99.0)
        verify(exactly = 1) {
            ship.applyWorldForce(last, last)
            ship.applyWorldTorque(last)
            ship.applyBodyForce(last, last)
            ship.applyBodyTorque(last)
            ship.applyModelForce(last, last)
            ship.applyModelTorque(last)
            ship.applyWorldForceToBodyPos(last, last)
            ship.applyWorldForceToModelPos(last, last)
        }
        verify(exactly = 1) { ship.applyWorldTorque(any()) }
        adapter.finishGameTick(true)
        adapter.finishGameTick(true)
        tick()
        verify(exactly = 1) { ship.applyWorldTorque(any()) }
        adapter.finishGameTick(false)
        repeat(2) { adapter.applyWorldTorque(3L, last) }
        tick()
        verify(exactly = 3) { ship.applyWorldTorque(any()) }
    }

    @Test
    fun aGameFrameCannotUndoAQueuedStaticChangeBeforeTheFirstStep() {
        val ship = mockk<PhysShip>(relaxed = true)
        every { physics.getShipById(3L) } returns ship
        every { ship.isStatic } returns true
        adapter.setStatic(3L, false)
        adapter.applyChanges(physics, frozen = true)
        adapter.applyWorldTorque(3L, Vector3d(1.0))
        adapter.finishGameTick(true)
        tick()
        tick()
        verifyOrder {
            ship.isStatic = false
            ship.isStatic = false
            ship.applyWorldTorque(any())
        }
        verify(exactly = 2) { ship.isStatic = false }
    }

    @Test
    fun frozenJointCallbackSeesRestoredBodyStateAndCanQueueChangesForTheSameTick() {
        val ship = mockk<PhysShip>(relaxed = true)
        var isStatic = true
        every { physics.getShipById(3L) } returns ship
        every { ship.isStatic } answers { isStatic }
        every { ship.isStatic = any() } answers { isStatic = firstArg() }
        adapter.setStatic(3L, false)
        adapter.applyChanges(physics, frozen = true)
        assertFalse(isStatic)

        isStatic = true
        val other: Long? = 5L
        adapter.disableCollisionBetween(3L, other)
        adapter.addJoint(joint(3L, other)) { id ->
            assertSame(inserted[id], adapter.getJointById(id))
            assertFalse(isStatic)
            verify(exactly = 1) { physics.disableCollisionBetween(3L, other) }
            adapter.setStatic(3L, true)
            adapter.enableCollisionBetween(3L, other)
        }
        adapter.applyChanges(physics, frozen = true)
        assertTrue(isStatic)
        verify(exactly = 1) { physics.enableCollisionBetween(3L, other) }
    }

    @Test
    fun batchCompletionCanChangeBodyStateBeforeTheFirstForce() {
        val ship = mockk<PhysShip>(relaxed = true)
        every { physics.getShipById(3L) } returns ship
        bodies.add(3L)
        val other: Long? = 5L
        adapter.disableCollisionBetween(3L, other)
        val result = adapter.addJointsWhenReady(mapOf(7 to joint(3L, null))).thenApply {
            verify(exactly = 1) { physics.disableCollisionBetween(3L, other) }
            adapter.setStatic(3L, true)
            adapter.enableCollisionBetween(3L, other)
            it
        }
        adapter.applyWorldTorque(3L, Vector3d(1.0))
        tick()

        assertEquals(mapOf(7 to 0), result.getNow(null))
        verifyOrder {
            physics.disableCollisionBetween(3L, other)
            ship.isStatic = true
            physics.enableCollisionBetween(3L, other)
            ship.applyWorldTorque(any())
        }
    }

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
    fun deletingOnePastedShipKeepsUnrelatedJoints() {
        val joints = (1L..9L).associate { it.toInt() to joint(it, it + 1) }
        val paste = PendingPaste(adapter, (1L..10L).toSet(), joints)
        bodies.addAll((1L..10L).filter { it != 4L })
        tick()
        assertFalse(paste.ready { true })
        paste.retainShips { it in bodies }
        tick()
        assertTrue(paste.ready { it in bodies })
        assertEquals(joints.keys - setOf(3, 4), paste.finish().keys)
        bodies.add(4L)
        tick()
        assertEquals(7, inserted.size)
    }

    @Test
    fun timeoutKeepsFinishedJointsAndPreventsLateInsertions() {
        val ids = setOf(1L, 2L, 3L)
        val first = PendingPaste(adapter, ids, mapOf(14 to joint(1, 2)))
        val second = PendingPaste(adapter, ids, mapOf(17 to joint(2, 3)))
        bodies.addAll(listOf(1L, 2L))
        tick()
        assertFalse(first.ready { it in bodies })
        assertEquals(mapOf(14 to 0), first.finish())
        assertTrue(second.finish().isEmpty())
        bodies.add(3L)
        tick()
        assertEquals(1, inserted.size)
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
