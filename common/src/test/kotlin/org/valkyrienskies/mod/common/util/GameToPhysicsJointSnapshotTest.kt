package org.valkyrienskies.mod.common.util

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.bodies.PhysVsBody
import org.valkyrienskies.core.api.ships.PhysShip
import org.valkyrienskies.core.internal.joints.VSJoint
import org.valkyrienskies.core.internal.world.VsiPhysLevel

class GameToPhysicsJointSnapshotTest {
    @Test fun aWorldEndpointIsResolvedOnThePhysicsThread() {
        val physics = mockk<VsiPhysLevel>(relaxed = true)
        every { physics.getAllPhysShips() } returns emptySet()
        val adapter = GameToPhysicsAdapter()
        val first: Long? = 3L
        val second: Long? = 4L
        adapter.disableCollisionBetween(3L, null)
        adapter.enableCollisionBetween(null, 4L)
        adapter.disableCollisionBetween(null, null)
        verify(exactly = 0) { physics.disableCollisionBetween(first, null) }
        adapter.physTick(physics, 1.0 / 60)
        verify(exactly = 1) { physics.disableCollisionBetween(first, null) }
        verify(exactly = 1) { physics.enableCollisionBetween(null, second) }
        verify(exactly = 0) { physics.disableCollisionBetween(null, null) }
    }

    @Test fun collisionAttachmentReplaysTheSavedWorldEndpoint() {
        val physics = mockk<VsiPhysLevel>(relaxed = true)
        val ship = mockk<PhysShip>()
        every { ship.id } returns 3L
        every { physics.groundBodyId } returns 1L
        every { physics.getBodyById(1L) } returns mockk<PhysVsBody>()
        val attachment = CollisionDisablerAttachment()
        attachment.set(-1L, true)
        attachment.physTick(ship, physics)
        attachment.markDirty()
        attachment.physTick(ship, physics)
        attachment.set(-1L, false)
        attachment.physTick(ship, physics)
        verify(exactly = 2) { physics.disableCollisionBetween(3L, null) }
        verify(exactly = 1) { physics.enableCollisionBetween(3L, null) }
    }

    @Test fun savedCollisionChangesWaitForBothBodiesAndReplayOnlyWhenAnEndpointChanges() {
        val physics = mockk<VsiPhysLevel>(relaxed = true)
        val ship = mockk<PhysShip>()
        val replacement = mockk<PhysShip>()
        every { ship.id } returns 3L
        every { replacement.id } returns 3L
        var other: PhysVsBody? = null
        every { physics.getBodyById(4L) } answers { other }
        val id: Long? = 4L
        every { physics.disableCollisionBetween(3L, id) } returns false
        val attachment = CollisionDisablerAttachment()
        attachment.set(4L, true)
        attachment.markDirty()
        repeat(5) { attachment.physTick(ship, physics) }
        verify(exactly = 0) { physics.disableCollisionBetween(3L, id) }
        other = mockk()
        repeat(5) { attachment.physTick(ship, physics) }
        verify(exactly = 1) { physics.disableCollisionBetween(3L, id) }
        other = null
        attachment.physTick(ship, physics)
        other = mockk()
        repeat(2) { attachment.physTick(ship, physics) }
        other = mockk()
        attachment.physTick(ship, physics)
        attachment.physTick(replacement, physics)
        verify(exactly = 4) { physics.disableCollisionBetween(3L, id) }
        other = null
        attachment.set(4L, false)
        attachment.physTick(replacement, physics)
        verify(exactly = 0) { physics.enableCollisionBetween(3L, id) }
        other = mockk()
        repeat(3) { attachment.physTick(replacement, physics) }
        verify(exactly = 1) { physics.enableCollisionBetween(3L, id) }
    }

    @Test fun snapshotsOwnTheirIndexesAndConnectedShipTraversal() {
        val joint = mockk<VSJoint>()
        every { joint.shipId0 } returns 3L
        every { joint.shipId1 } returns 4L
        val ids = mutableSetOf(9)
        val byShip = mutableMapOf(3L to ids, 4L to ids)
        val byId = mutableMapOf(9 to joint)
        val physics = mockk<VsiPhysLevel>(relaxed = true)
        every { physics.getJointsByShipIds() } answers { byShip }
        every { physics.getAllJoints() } answers { byId }
        every { physics.getAllPhysShips() } returns emptySet()
        val adapter = GameToPhysicsAdapter()
        adapter.physTick(physics, 1.0 / 60.0)
        ids.clear()
        byShip.clear()
        byId.clear()
        assertEquals(setOf(9), adapter.getJointsFromShip(3))
        assertEquals(joint, adapter.getJointById(9))
        assertEquals(setOf(3L, 4L), adapter.getAllConnectedShips(3).toSet())
        adapter.physTick(physics, 1.0 / 60.0)
        assertEquals(emptyMap<Int, VSJoint>(), adapter.getAllJoints())
    }
}
