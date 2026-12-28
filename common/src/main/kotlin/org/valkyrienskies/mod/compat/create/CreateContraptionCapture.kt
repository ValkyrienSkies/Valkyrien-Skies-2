package org.valkyrienskies.mod.compat.create

import com.simibubi.create.content.contraptions.ControlledContraptionEntity
import com.simibubi.create.content.contraptions.IControlContraption
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.entity.EntityTypeTest
import org.valkyrienskies.mod.mixinducks.mod_compat.create.IMixinControlledContraptionEntity
import java.util.stream.Stream

/** Only call when Create is loaded. */
object CreateContraptionCapture {
    // Keeps out blocks the glue only touches
    private const val GLUE_FACE_MARGIN = 1.0E-7

    @JvmStatic
    fun controlsContraption(entity: BlockEntity?): Boolean = entity is IControlContraption

    /** Null if the entity is neither glue nor a controlled contraption. */
    @JvmStatic
    fun isOwnedBy(entity: Entity, voxels: Set<BlockPos>): Boolean? {
        if (entity is SuperGlueEntity) {
            return gluedCells(entity).anyMatch(voxels::contains)
        }
        if (entity !is ControlledContraptionEntity) return null
        val controller = (entity as IMixinControlledContraptionEntity).grabController() ?: return false
        return controller.blockPosition in voxels
    }

    @JvmStatic
    fun gluesUnmovedBlocks(entity: Entity, voxels: Set<BlockPos>): Boolean =
        entity is SuperGlueEntity && gluedCells(entity).anyMatch { it !in voxels && !entity.level().getBlockState(it).isAir }

    private fun gluedCells(glue: SuperGlueEntity): Stream<BlockPos> =
        BlockPos.betweenClosedStream(glue.boundingBox.deflate(GLUE_FACE_MARGIN))

    @JvmStatic
    fun findControlledContraptions(level: Level, voxels: Set<BlockPos>): List<Entity> {
        if (level !is ServerLevel) return emptyList()
        if (voxels.none { level.getBlockEntity(it) is IControlContraption }) return emptyList()
        return level.getEntities(EntityTypeTest.forClass(ControlledContraptionEntity::class.java)) {
            !it.isRemoved && isOwnedBy(it, voxels) == true
        }
    }
}
