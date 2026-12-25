package org.valkyrienskies.mod.common

import org.valkyrienskies.mod.common.fluid.RetainedFluidBlockInteractions
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.saveddata.SavedData
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.core.internal.world.VsiPipeline
import org.valkyrienskies.mod.common.fluid.WorldFluidOutflowManager
import org.valkyrienskies.mod.common.fluid.FractionalFluidSources
import org.valkyrienskies.mod.common.util.SplittingDisablerAttachment

/**
 * This class saves/loads ship data for a world.
 *
 * This is only a temporary solution, and should be replaced eventually because it is very inefficient.
 */
class ShipSavedData : SavedData() {

    companion object {
        const val SAVED_DATA_ID = "vs_ship_data"
        private const val QUERYABLE_SHIP_DATA_NBT_KEY = "queryable_ship_data"
        private const val CHUNK_ALLOCATOR_NBT_KEY = "chunk_allocator"
        private const val PIPELINE_NBT_KEY = "vs_pipeline"
        private const val FLUID_PARCELS_NBT_KEY = "vs_fluid_parcels"
        private const val FRACTIONAL_SOURCES_NBT_KEY = "vs_fractional_sources"
        private const val FLUID_BLOCK_INTERACTIONS_NBT_KEY = "vs_fluid_block_interactions"

        fun createEmpty(): ShipSavedData {
            return ShipSavedData().apply { pipeline = vsCore.newPipeline() }
        }

        @JvmStatic
        fun load(compoundTag: CompoundTag): ShipSavedData {
            val logger = org.slf4j.LoggerFactory.getLogger("VS2")
            val data = ShipSavedData()

            // Read bytes from the [CompoundTag]
            val queryableShipDataAsBytes = compoundTag.getByteArray(QUERYABLE_SHIP_DATA_NBT_KEY)
            val chunkAllocatorAsBytes = compoundTag.getByteArray(CHUNK_ALLOCATOR_NBT_KEY)
            val pipelineAsBytes = compoundTag.getByteArray(PIPELINE_NBT_KEY)

            logger.info(" ShipSavedData.load(): pipeline bytes = {} KB, legacy queryable = {} KB, legacy allocator = {} KB",
                pipelineAsBytes.size / 1024, queryableShipDataAsBytes.size / 1024, chunkAllocatorAsBytes.size / 1024)

            try {
                if (compoundTag.contains(FLUID_BLOCK_INTERACTIONS_NBT_KEY))
                    data.fluidBlockInteractions.load(compoundTag.getCompound(FLUID_BLOCK_INTERACTIONS_NBT_KEY))
                if (compoundTag.contains(FRACTIONAL_SOURCES_NBT_KEY)) {
                    data.fractionalFluidSources.load(compoundTag.getCompound(FRACTIONAL_SOURCES_NBT_KEY))
                }
                if (compoundTag.contains(FLUID_PARCELS_NBT_KEY)) {
                    data.fluidOutflowManager.load(compoundTag.getCompound(FLUID_PARCELS_NBT_KEY))
                }
                if (pipelineAsBytes.isNotEmpty()) {
                    data.pipeline = vsCore.newPipeline(pipelineAsBytes)
                    logger.info(" ShipSavedData.load(): loaded pipeline from {} KB of data", pipelineAsBytes.size / 1024)
                } else if (queryableShipDataAsBytes.isNotEmpty() && chunkAllocatorAsBytes.isNotEmpty()) {
                    data.pipeline = vsCore.newPipelineLegacyData(queryableShipDataAsBytes, chunkAllocatorAsBytes)
                    logger.info(" ShipSavedData.load(): loaded pipeline from legacy data")
                } else {
                    throw IllegalStateException("Couldn't find serialized ship data")
                }
                val legacyShipData = !compoundTag.contains(FLUID_PARCELS_NBT_KEY) &&
                    !compoundTag.contains(FRACTIONAL_SOURCES_NBT_KEY) && !compoundTag.contains(FLUID_BLOCK_INTERACTIONS_NBT_KEY)
                if (legacyShipData) {
                    for (ship in data.pipeline.shipWorld.allShips) {
                        (ship as VsiServerShip).setAttachmentBeforeLoad(SplittingDisablerAttachment(true))
                    }
                }
            } catch (ex: Exception) {
                logger.error(" ShipSavedData.load(): FAILED to load pipeline: {}", ex.message)
                data.loadingException = ex
            }
            return data
        }
    }

    lateinit var pipeline: VsiPipeline
    val fluidOutflowManager = WorldFluidOutflowManager()
    val fractionalFluidSources = FractionalFluidSources()
    val fluidBlockInteractions = RetainedFluidBlockInteractions()

    var loadingException: Throwable? = null
        private set

    override fun save(compoundTag: CompoundTag): CompoundTag {
        val logger = org.slf4j.LoggerFactory.getLogger("VS2")
        val bytes = vsCore.serializePipeline(pipeline)
        logger.info(" ShipSavedData.save(): pipeline bytes = {} KB", bytes.size / 1024)
        compoundTag.putByteArray(PIPELINE_NBT_KEY, bytes)
        compoundTag.put(FLUID_PARCELS_NBT_KEY, fluidOutflowManager.save())
        compoundTag.put(FRACTIONAL_SOURCES_NBT_KEY, fractionalFluidSources.save())
        compoundTag.put(FLUID_BLOCK_INTERACTIONS_NBT_KEY, fluidBlockInteractions.save())

        return compoundTag
    }

    /**
     * Always report as dirty since ship physics transforms change every tick.
     */
    override fun isDirty(): Boolean {
        return true
    }
}
