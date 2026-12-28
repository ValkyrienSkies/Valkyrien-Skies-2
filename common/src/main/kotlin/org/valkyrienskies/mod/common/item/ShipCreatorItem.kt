package org.valkyrienskies.mod.common.item

import net.minecraft.server.level.ServerLevel
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.block.state.BlockState
import org.slf4j.LoggerFactory
import org.valkyrienskies.mod.common.assembly.ShipAssembler
import org.valkyrienskies.mod.common.assembly.finishPlayerAssembly
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getShipManagingPos
import java.util.function.DoubleSupplier
import kotlin.math.max

class ShipCreatorItem(
    properties: Properties, private val scale: DoubleSupplier, private val minScaling: DoubleSupplier
) : VSItem(properties) {

    override fun useOn(ctx: UseOnContext): InteractionResult {
        val level = ctx.level as? ServerLevel ?: return super.useOn(ctx)
        val blockPos = ctx.clickedPos
        val blockState: BlockState = level.getBlockState(blockPos)

        if (!level.isClientSide) {
            val parentShip = ctx.level.getShipManagingPos(blockPos)
            if (!blockState.isAir) {
                // Make a ship
                val dimensionId = level.dimensionId

                val scale = scale.asDouble
                val minScaling = minScaling.asDouble

                LoggerFactory.getLogger("VS2").info(" ShipCreatorItem: creating ship at $blockPos (block=$blockState, dim=$dimensionId, scale=$scale)")

                // A ship made on another ship is also scaled by that ship's scale, so the result must stay at least minScaling
                val shipScale = if (parentShip == null) scale
                    else max(scale, minScaling / parentShip.transform.scaling.x())
                val blocks = setOf(blockPos)
                ShipAssembler.assembleToShipFull(level, blocks, shipScale)
                    .finishPlayerAssembly(level, blocks, ctx.player)
            }
        }

        return super.useOn(ctx)
    }
}
