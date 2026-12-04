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

/**
 * Server reach checks on scaled ships must measure to the block's surface, not its center: at 10x the center
 * of a block is 5 blocks behind the face the client clicked, which made block placement fail server-side.
 */
class ShipReachDistanceTest {
    companion object {
        @JvmStatic @BeforeAll fun bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() }
    }

    private val cell = BlockPos(-28669952, 128, 12290048)
    private val level = mockk<Level>()
    private val ship = mockk<Ship>()

    @BeforeEach fun setUp() {
        mockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")
        // 10x ship whose cell occupies world [0,10]^3, rotated a quarter turn so axes don't trivially line up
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

    @AfterEach fun tearDown() = unmockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")

    @Test fun `reach on a 10x ship is measured to the block face`() {
        val eye = Vec3(13.0, 5.0, 5.0) // 3 blocks from the +x face, 8 from the center
        assertEquals(9.0, level.squaredDistanceToPhysicalBlock(cell, eye), 1e-6)
        val hit = BlockHitResult(Vec3.atCenterOf(cell), Direction.UP, cell, false)
        assertEquals(9.0, level.squaredDistanceToUseHit(hit, eye), 1e-6)
    }

    @Test fun `eye inside a scaled block is at zero distance`() {
        assertEquals(0.0, level.squaredDistanceToPhysicalBlock(cell, Vec3(2.0, 9.0, 4.0)), 1e-6)
    }
}
