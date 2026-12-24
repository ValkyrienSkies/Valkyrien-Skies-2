package org.valkyrienskies.mod.common

import io.mockk.every
import io.mockk.mockk
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import org.joml.Matrix4d
import org.joml.Vector3d
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.internal.ships.VsiQueryableShipData
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.mod.common.util.DimensionIdProvider

class ShipInteractionQueryTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val cell = BlockPos(-28669952, 128, 12290048)
    private val ship = mockk<ServerShip>()
    private val ships = mockk<VsiQueryableShipData<ServerShip>>()
    private val level: Level = mockk<ServerLevel>(moreInterfaces = arrayOf(DimensionIdProvider::class)).also { level ->
        val server = mockk<MinecraftServer>(moreInterfaces = arrayOf(IShipObjectWorldServerProvider::class))
        val world = mockk<VsiServerShipWorld>()
        every { level.server } returns server
        every { (level as DimensionIdProvider).dimensionId } returns "test"
        every { (server as IShipObjectWorldServerProvider).shipObjectWorld } returns world
        every { world.allShips } returns ships
        every { world.isChunkInShipyard(any(), any(), "test") } returns false
        every { world.isChunkInShipyard(cell.x shr 4, cell.z shr 4, "test") } returns true
        every { ships.getByChunkPos(cell.x shr 4, cell.z shr 4, "test") } returns ship
        every { ship.id } returns 1L
    }

    @Test
    fun shipyardSearchUsesRotatedScaledBoundsAndSkipsTheOrigin() {
        val transform = Matrix4d().translation(12.0, 65.0, 7.0).rotateY(Math.PI / 4).scale(2.0)
            .translate(-cell.x.toDouble(), -cell.y.toDouble(), -cell.z.toDouble())
        every { ship.shipToWorld } returns transform
        val neighbor = mockk<ServerShip>()
        every { neighbor.id } returns 2L
        every { neighbor.worldToShip } returns Matrix4d().translation(200.0, 0.0, 0.0).rotateY(Math.PI / 2).scale(0.5)
        every { ships.getIntersecting(any(), "test") } answers {
            val box = firstArg<AABBdc>()
            assertEquals(12.0 - 2.0 * Math.sqrt(2.0), box.minX(), 1e-6)
            assertEquals(67.0, box.maxY(), 1e-6)
            assertEquals(7.0 + 2.0 * Math.sqrt(2.0), box.maxZ(), 1e-6)
            listOf(ship, neighbor)
        }

        val points = level.transformToNearbyShipsAndWorld(cell.x.toDouble(), 128.0, cell.z.toDouble(), 1.0)
        assertEquals(2, points.size)
        assertEquals(0.0, points.first().distance(12.0, 65.0, 7.0), 1e-6)
        assertEquals(0.0, points.last().distance(203.5, 32.5, -6.0), 1e-6)
    }

    @Test
    fun worldSearchKeepsTheOriginalRadiusAndVisitsOnlyShips() {
        every { ship.worldToShip } returns Matrix4d().translation(10.0, 2.0, 1.0)
        every { ships.getIntersecting(any(), "test") } answers {
            assertEquals(AABBd(2.5, 4.5, 6.5, 3.5, 5.5, 7.5), AABBd(firstArg<AABBdc>()))
            listOf(ship)
        }

        assertEquals(listOf(Vector3d(13.0, 7.0, 8.0)), level.transformToNearbyShipsAndWorld(3.0, 5.0, 7.0, .5))
    }
}
