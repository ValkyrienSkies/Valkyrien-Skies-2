package org.valkyrienskies.mod.common

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.Level
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4d
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.internal.ships.VsiQueryableShipData

class ShipReachDistanceTest {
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

    @BeforeEach
    fun setUp() {
        mockkStatic(Level::squaredDistanceToPhysicalBlock)
        val toWorld = Matrix4d().translation(5.0, 5.0, 5.0).rotateY(Math.PI / 2).scale(10.0)
            .translate(-cell.x - 0.5, -cell.y - 0.5, -cell.z - 0.5)
        val ships = mockk<VsiQueryableShipData<Ship>>()
        every { level.allShips } returns ships
        every { ships.getSplitPieces(1L) } returns emptyList()
        every { level.getShipManagingPos(any<BlockPos>()) } returns ship
        every { level.toWorldCoordinates(any<Vec3>()) } answers { secondArg() }
        every { ship.id } returns 1L
        every { ship.shipToWorld } returns toWorld
        every { ship.worldToShip } returns toWorld.invert(Matrix4d())
    }

    @AfterEach
    fun tearDown() = unmockkStatic(Level::squaredDistanceToPhysicalBlock)

    @Test
    fun `reach on a 10x ship is measured to the block face`() {
        val eye = Vec3(13.0, 5.0, 5.0)
        assertEquals(9.0, level.squaredDistanceToPhysicalBlock(cell, eye), 1e-6)
        val hit = BlockHitResult(Vec3.atCenterOf(cell), Direction.UP, cell, false)
        assertEquals(9.0, level.squaredDistanceToUseHit(hit, eye), 1e-6)
    }

    @Test
    fun `eye inside a scaled block is at zero distance`() {
        assertEquals(0.0, level.squaredDistanceToPhysicalBlock(cell, Vec3(2.0, 9.0, 4.0)), 1e-6)
    }

    @Test
    fun `world blocks still use the center for mining and placement`() {
        val pos = BlockPos.ZERO
        every { level.getShipManagingPos(pos) } returns null
        val eye = Vec3(4.5, .5, .5)
        val hit = BlockHitResult(Vec3(1.0, .5, .5), Direction.EAST, pos, false)
        assertEquals(16.0, level.squaredDistanceToPhysicalBlock(pos, eye))
        assertEquals(16.0, level.squaredDistanceToUseHit(hit, eye))
    }
}
