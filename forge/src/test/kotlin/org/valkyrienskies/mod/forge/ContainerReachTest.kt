package org.valkyrienskies.mod.forge

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.phys.Vec3
import net.minecraftforge.network.NetworkHooks
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.common.isBlockInShipyard
import org.valkyrienskies.mod.common.squaredDistanceToPhysicalBlock
import org.valkyrienskies.mod.forge.common.ContainerReach

class ContainerReachTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            mockkStatic(NetworkHooks::class) {
                every { NetworkHooks.init() } just Runs
                Bootstrap.bootStrap()
            }
        }
    }

    private val player = mockk<Player>()
    private val block = mockk<BlockEntity>()
    private val level = mockk<Level>()

    @Test
    fun `detached or replaced containers are invalid before checking distance`() {
        every { block.level } returns null
        assertFalse(ContainerReach.stillValid(block, player, 8.0))
        every { block.level } returns level
        every { block.blockPos } returns BlockPos.ZERO
        every { level.getBlockEntity(BlockPos.ZERO) } returns mockk()
        assertFalse(ContainerReach.stillValid(block, player, 8.0))
    }

    @Test
    fun `world containers keep the vanilla distance to the block center`() {
        mockkStatic(Level::squaredDistanceToPhysicalBlock) {
            every { block.level } returns level
            every { block.blockPos } returns BlockPos.ZERO
            every { level.getBlockEntity(BlockPos.ZERO) } returns block
            every { level.isBlockInShipyard(BlockPos.ZERO) } returns false
            every { player.distanceToSqr(.5, .5, .5) } returns 64.0
            assertTrue(ContainerReach.stillValid(block, player, 8.0))
            assertFalse(ContainerReach.stillValid(block, player, 7.99))
        }
    }

    @Test
    fun `ship containers use physical distance with fractional Forge reach`() {
        val pos = BlockPos(-28669952, 128, 12290048)
        mockkStatic(Level::squaredDistanceToPhysicalBlock) {
            every { block.level } returns level
            every { block.blockPos } returns pos
            every { level.getBlockEntity(pos) } returns block
            every { level.isBlockInShipyard(pos) } returns true
            every { player.position() } returns Vec3.ZERO
            every { level.squaredDistanceToPhysicalBlock(pos, Vec3.ZERO) } returns 3.5 * 3.5
            assertTrue(ContainerReach.stillValid(block, player, 3.5))
            assertFalse(ContainerReach.stillValid(block, player, 3.49))
        }
    }
}
