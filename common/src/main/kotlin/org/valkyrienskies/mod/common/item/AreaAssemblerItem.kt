package org.valkyrienskies.mod.common.item

import net.minecraft.core.BlockPos
import net.minecraft.core.Vec3i
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.block.state.BlockState
import org.joml.primitives.AABBi
import org.valkyrienskies.core.util.datastructures.DenseBlockPosSet
import org.valkyrienskies.mod.api.toJOMLd
import org.valkyrienskies.mod.api.toMinecraft
import org.valkyrienskies.mod.common.assembly.ShipAssembler
import org.valkyrienskies.mod.common.assembly.assembleClassic
import org.valkyrienskies.mod.common.assembly.finishPlayerAssembly
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getLoadedShipManagingPos
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.toJOML
import java.util.function.DoubleSupplier

class AreaAssemblerItem(
    properties: Properties, private val scale: DoubleSupplier, private val minScaling: DoubleSupplier, private val classicAssembler: Boolean = false
) : VSItem(properties) {

    override fun useOn(ctx: UseOnContext): InteractionResult {
        val level = ctx.level as? ServerLevel ?: return super.useOn(ctx)
        val blockPos = ctx.clickedPos
        val blockState: BlockState = level.getBlockState(blockPos)
        val item = ctx.itemInHand

        if (item.item !is AreaAssemblerItem) {
            return InteractionResult.FAIL
        }

        if (!level.isClientSide) {
            if (!blockState.isAir) {
                // Make a ship
                val dimensionId = level.dimensionId

                if (item.tag != null && item.tag!!.contains("firstPosX")) {
                    val firstPosX = item.tag!!.getInt("firstPosX")
                    val firstPosY = item.tag!!.getInt("firstPosY")
                    val firstPosZ = item.tag!!.getInt("firstPosZ")
                    if (level.shipObjectWorld.isBlockInShipyard(blockPos.x, blockPos.y, blockPos.z, dimensionId) != level.shipObjectWorld.isBlockInShipyard(firstPosX, firstPosY, firstPosZ, dimensionId)) {
                        ctx.player?.sendSystemMessage(Component.literal("Cannot assemble between ship and world!"))
                    } else if (level.getLoadedShipManagingPos(blockPos) != level.getLoadedShipManagingPos(Vec3i(firstPosX, firstPosY, firstPosZ))) {
                        ctx.player?.sendSystemMessage(Component.literal("Cannot assemble something between two ships!"))
                    } else {
                        val blockAABB = AABBi(blockPos.toJOML(), Vec3i(firstPosX, firstPosY, firstPosZ).toJOML())
                        blockAABB.correctBounds()
                        val lowerCorner = BlockPos(blockAABB.minX, blockAABB.minY, blockAABB.minZ)
                        val upperCorner = BlockPos(blockAABB.maxX, blockAABB.maxY, blockAABB.maxZ)

                        val positions = BlockPos.betweenClosed(lowerCorner, upperCorner)
                        val assembly = if (classicAssembler) {
                            val denseSet = DenseBlockPosSet()
                            positions.forEach { denseSet.add(it.toJOML()) }
                            val center = lowerCorner.toJOMLd().add(upperCorner.toJOMLd()).div(2.0)
                            assembleClassic(BlockPos.containing(center.toMinecraft()), denseSet, level)
                        } else {
                            val blocks = positions.map { it.immutable() }.toSet()
                            if (blocks.none { ShipAssembler.isValidShipBlock(level.getBlockState(it)) }) {
                                ctx.player?.sendSystemMessage(Component.translatable("item.valkyrienskies.area_assembler.no_valid_blocks"))
                                null
                            } else {
                                ShipAssembler.assembleToShipFull(level, blocks, 1.0, true)
                            }
                        }

                        assembly?.finishPlayerAssembly(level, positions, ctx.player)

                    }
                    item.tag!!.remove("firstPosX")
                    item.tag!!.remove("firstPosY")
                    item.tag!!.remove("firstPosZ")
                } else {
                    item.tag = item.orCreateTag.apply {
                        putInt("firstPosX", blockPos.x)
                        putInt("firstPosY", blockPos.y)
                        putInt("firstPosZ", blockPos.z)
                    }
                    ctx.player?.sendSystemMessage(
                        Component.literal("First block selected: (${blockPos.x}, ${blockPos.y}, ${blockPos.z})"))
                }
            }
        }

        return super.useOn(ctx)
    }
}
