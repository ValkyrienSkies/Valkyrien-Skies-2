package org.valkyrienskies.mod.common.assembly

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.server.Bootstrap
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import org.joml.Vector3d
import org.joml.primitives.AABBi
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.physics.blockstates.BoxesBlockShape
import org.valkyrienskies.core.api.physics.blockstates.SolidState
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.internal.VsiCore
import org.valkyrienskies.core.internal.physics.blockstates.VsiBlockState
import org.valkyrienskies.core.internal.world.chunks.VsiBlockType
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.assembly.ShipAssembler.AssembleContext
import org.valkyrienskies.mod.common.vsCore

@OptIn(PhysTickOnly::class)
class PlayerAssemblyTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val ship = mockk<ServerShip>(relaxUnitFun = true)
    private val player = mockk<Player>(relaxUnitFun = true)

    private fun assemble(withSolid: Boolean) {
        val level = mockk<ServerLevel>()
        val core = mockk<VsiCore>(relaxed = true)
        val source = BlockPos(-2, 80, 2)
        val target = BlockPos(-28000000, 128, 12000000)
        val moved = AssembleContext(ship, Vector3d(-1.0, 80.5, 2.5), Vector3d(-27999999.0, 128.5, 12000000.5))
        every { ship.slug } returns "Birch"
        every { level.getBlockState(target) } returns Blocks.OAK_LEAVES.defaultBlockState()
        every { level.getBlockState(target.east()) } returns if (withSolid) Blocks.STONE.defaultBlockState()
            else Blocks.AIR.defaultBlockState()
        mockkStatic(::vsCore) {
            mockkObject(BlockStateInfo) {
                every { vsCore } returns core
                for (block in listOf(Blocks.OAK_LEAVES, Blocks.STONE)) {
                    val type = mockk<VsiBlockType>()
                    val shape = mockk<BoxesBlockShape>()
                    val solid = mockk<SolidState>()
                    every { shape.positiveBoxes } returns if (block == Blocks.STONE) listOf(AABBi(0, 0, 0, 15, 15, 15))
                        else emptyList()
                    every { shape.collisionPoints } returns emptyList()
                    every { solid.shape } returns shape
                    every { BlockStateInfo.get(block.defaultBlockState()) } returns (200.0 to type)
                    every { core.blockTypes.getState(type) } returns VsiBlockState(solid, null)
                }
                moved.finishPlayerAssembly(level, listOf(source, source.east()), player)
            }
        }
    }

    @Test
    fun `massive leaves and an empty destination keep the ship static with a warning`() {
        assemble(false)
        verify(exactly = 1) { ship.isStatic = true }
        verify { player.sendSystemMessage(match {
            (it.contents as TranslatableContents).key == "command.valkyrienskies.shipify.no_collision"
        }) }
    }

    @Test
    fun `a solid block among leaves keeps normal assembly physics`() {
        assemble(true)
        verify(exactly = 0) { ship.isStatic = any() }
        verify { player.sendSystemMessage(match {
            (it.contents as TranslatableContents).key == "command.valkyrienskies.shipify.success_one"
        }) }
    }
}
