package org.valkyrienskies.mod.common.entity

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.joml.Vector3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.internal.physics.PhysicsEntityData
import org.valkyrienskies.core.internal.physics.PhysicsEntityServer
import org.valkyrienskies.core.internal.physics.VSSphereCollisionShapeData
import org.valkyrienskies.core.internal.world.VsiServerShipWorld

class PhysicsEntityRegistrationTest {
    private val loaded = mutableMapOf<Long, PhysicsEntityServer>()
    private val original = PhysicsEntityData(125L, mockk(), mockk(), Vector3d(1.0), Vector3d(), VSSphereCollisionShapeData(1.5))
    private var nextId = 125L
    private val world = mockk<VsiServerShipWorld> {
        every { retrieveLoadedPhysicsEntities() } returns loaded
        every { allBodies.contains(any<Long>()) } answers { firstArg<Long>() == 126L }
        every { dimensionToGroundBodyIdImmutable } returns mapOf("ground" to 127L)
        every { allocateShipId("world") } answers { nextId++ }
        every { createPhysicsEntity(any(), "world") } answers {
            val data = firstArg<PhysicsEntityData>()
            check(data.shipId !in loaded)
            PhysicsEntityServer(data.shipId, "world", data.linearVelocity, data.angularVelocity, data.inertiaData,
                data.transform, data.transform, 0, data.collisionShapeData).also { loaded[it.id] = it }
        }
        every { deletePhysicsEntity(any()) } answers { check(loaded.remove(firstArg<Long>()) != null) }
    }

    @Test fun `a second entity with the same saved id receives its own persistent id`() {
        val first = PhysicsEntityRegistration()
        val second = PhysicsEntityRegistration()
        assertSame(original, first.attach(world, "world", original))
        val assigned = second.attach(world, "world", original.copy())
        assertEquals(original.copy(shipId = 128L), assigned)
        assertNotSame(first.body, second.body)
        assertSame(first.body, loaded[125L])
        assertSame(second.body, loaded[128L])
        second.detach()
        assertSame(first.body, loaded[125L])
        assertNull(loaded[128L])
        assertSame(assigned, second.attach(world, "world", assigned))
        assertSame(second.body, loaded[128L])
    }

    @Test fun `repeated callbacks and a stale unload cannot remove a replacement`() {
        val stale = PhysicsEntityRegistration()
        stale.attach(world, "world", original)
        val first = stale.body
        stale.attach(world, "world", original)
        assertSame(first, stale.body)
        loaded.clear()
        val fresh = PhysicsEntityRegistration()
        fresh.attach(world, "world", original)
        stale.detach()
        assertSame(fresh.body, loaded[125L])
        fresh.detach()
        fresh.detach()
        assertNull(loaded[125L])
        verify(exactly = 2) { world.createPhysicsEntity(any(), "world") }
        verify(exactly = 1) { world.deletePhysicsEntity(125L) }
    }
}
