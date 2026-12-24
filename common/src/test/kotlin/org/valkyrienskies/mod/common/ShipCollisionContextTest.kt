package org.valkyrienskies.mod.common

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4d
import org.joml.primitives.AABBd
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.core.internal.ships.VsiQueryableShipData

class ShipCollisionContextTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val cell = BlockPos(-28669952, 128, 12290048)
    private val level = mockk<Level>()
    private val ship = mockk<Ship>()
    private val ships = mockk<VsiQueryableShipData<Ship>>()
    private val entity = mockk<Entity>()
    private val bounds = AABB(-.3, 84.0, -.3, .3, 85.8, .3)

    @BeforeEach
    fun setUp() {
        mockkStatic(::collisionBottomInBlockSpace)
        every { entity.level() } returns level
        every { entity.position() } returns Vec3(0.0, 84.0, 0.0)
        every { entity.blockPosition() } returns BlockPos(0, 84, 0)
        every { entity.boundingBox } returns bounds
        every { level.isBlockInShipyard(any<BlockPos>()) } returns false
        every { level.getShipManagingPos(cell) } returns ship
        every { level.allShips } returns ships
        every { ships.getSplitPieces(1L) } returns emptyList()
        every { ship.id } returns 1L
    }

    @AfterEach
    fun tearDown() = unmockkStatic(::collisionBottomInBlockSpace)

    private fun localFrame(y: Double, roll: Double = 0.0, scale: Double = 1.0) =
        Matrix4d().translation(0.0, y, 0.0).rotateZ(roll).scale(scale)
            .translate(-cell.x - .5, -cell.y - 1.0, -cell.z - .5)

    @Test
    fun `scaled ships retain the height captured by the collision context`() {
        every { ship.worldToShip } returns localFrame(84.0, scale = 2.0).invert()
        assertEquals(129.0, collisionBottomInBlockSpace(entity, cell, 84.0), 1e-6)
        assertEquals(128.9, collisionBottomInBlockSpace(entity, cell, 83.8), 1e-6)
    }

    @Test
    fun `the lowest corner in ship space supports a rolled or inverted deck`() {
        every { ship.worldToShip } returns localFrame(83.7, Math.PI / 4).invert()
        assertEquals(129.0, collisionBottomInBlockSpace(entity, cell, 84.0), 1e-6)
        every { ship.worldToShip } returns localFrame(85.8, Math.PI).invert()
        assertEquals(129.0, collisionBottomInBlockSpace(entity, cell, 84.0), 1e-6)
    }

    @Test
    fun `a split ship uses the piece nearest the player`() {
        fun piece(y: Double) = ShipPhysicalPiece(1, "test", AABBd(-.5, y - 1.0, -.5, .5, y, .5),
            localFrame(y), emptyList())
        every { ships.getSplitPieces(1L) } returns listOf(piece(190.0), piece(84.0))
        assertEquals(129.0, collisionBottomInBlockSpace(entity, cell, 84.0), 1e-6)
    }

    @Test
    fun `world queries and already local positions keep the original height`() {
        every { level.getShipManagingPos(BlockPos.ZERO) } returns null
        assertEquals(84.0, collisionBottomInBlockSpace(entity, BlockPos.ZERO, 84.0))
        assertEquals(84.0, collisionBottomInBlockSpace(null, cell, 84.0))
        every { level.isBlockInShipyard(any<BlockPos>()) } returns true
        assertEquals(129.0, collisionBottomInBlockSpace(entity, cell, 129.0))
    }
}
