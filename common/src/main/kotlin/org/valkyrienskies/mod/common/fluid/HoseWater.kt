package org.valkyrienskies.mod.common.fluid

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.material.Fluids
import org.joml.Vector3i
import org.valkyrienskies.core.internal.world.VsiFluidBucket
import org.valkyrienskies.mod.common.config.MassDatapackResolver
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getLoadedShipManagingPos
import org.valkyrienskies.mod.common.vsPipeline
import org.valkyrienskies.mod.compat.create.HosePulleyMode
import java.util.function.IntPredicate

object HoseWater {
    private val water = IntPredicate { MassDatapackResolver.getFlowingFluid(it)?.source == Fluids.WATER }

    @JvmStatic
    fun reserve(pulley: BlockEntity, tip: BlockPos): VsiFluidBucket? {
        val level = pulley.level as? ServerLevel ?: return null
        if (!level.server.isSameThread || pulley.isRemoved ||
            (pulley as? HosePulleyMode.Provider)?.`vs$getHoseMode`() != HosePulleyMode.SHIP) return null
        val ship = level.getLoadedShipManagingPos(pulley.blockPos) ?: return null
        if (!level.hasChunkAt(tip) || !level.getBlockState(tip).fluidState.isEmpty) return null
        val pipeline = level.server.vsPipeline
        val world = pipeline.shipWorld
        val snapshot = world.getFluidGameplaySnapshot(ship.id) ?: return null
        if (snapshot.dimensionId != level.dimensionId || !snapshot.floodingIncluded) return null
        val body = ShipFluidInteraction.bodyFor(world, ship.id) ?: return null
        val voxel = body.getFloodedVoxel(tip.x, tip.y, tip.z) ?: return null
        if (RetainedFluidContact.volume(voxel, water) <= 0) return null
        val ids = MassDatapackResolver.fluidTypesForClient().keys.filter { water.test(it) }.toIntArray()
        return pipeline.reserveFluidBucket(ship.id, Vector3i(tip.x, tip.y, tip.z), ids)
    }

    @JvmStatic
    fun available(pulley: BlockEntity, tip: BlockPos) = reserve(pulley, tip)?.use { true } == true
}
