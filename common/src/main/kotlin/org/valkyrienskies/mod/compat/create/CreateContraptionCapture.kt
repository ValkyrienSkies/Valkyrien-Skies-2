package org.valkyrienskies.mod.compat.create

import com.simibubi.create.content.contraptions.ControlledContraptionEntity
import com.simibubi.create.content.contraptions.IControlContraption
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.entity.EntityTypeTest
import org.valkyrienskies.mod.mixinducks.mod_compat.create.IMixinControlledContraptionEntity

/** Only call when Create is loaded. */
object CreateContraptionCapture {

    @JvmStatic
    fun controlsContraption(entity: BlockEntity?): Boolean = entity is IControlContraption

    @JvmStatic
    fun isControlledBy(entity: Entity, voxels: Set<BlockPos>): Boolean? {
        if (entity !is ControlledContraptionEntity) return null
        val controller = (entity as IMixinControlledContraptionEntity).grabController() ?: return false
        return controller.blockPosition in voxels
    }

    @JvmStatic
    fun findControlledContraptions(level: Level, voxels: Set<BlockPos>): List<Entity> {
        if (level !is ServerLevel) return emptyList()
        if (voxels.none { level.getBlockEntity(it) is IControlContraption }) return emptyList()
        return level.getEntities(EntityTypeTest.forClass(ControlledContraptionEntity::class.java)) {
            !it.isRemoved && isControlledBy(it, voxels) == true
        }
    }
}
