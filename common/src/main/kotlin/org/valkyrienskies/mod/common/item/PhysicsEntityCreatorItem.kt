package org.valkyrienskies.mod.common.item

import net.minecraft.server.level.ServerLevel
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Item
import net.minecraft.world.item.context.UseOnContext
import org.joml.Vector3d
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.entity.VSPhysicsEntity
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toJOMLD
import org.valkyrienskies.mod.common.vsCore

@OptIn(GameTickOnly::class)
class PhysicsEntityCreatorItem(properties: Properties) : VSItem(properties) {
    override fun useOn(ctx: UseOnContext): InteractionResult {
        val level = ctx.level as? ServerLevel ?: return super.useOn(ctx)
        val entity = ValkyrienSkiesMod.PHYSICS_ENTITY_TYPE.create(level) ?: return InteractionResult.FAIL
        val radius = 0.5
        val position = ctx.clickLocation.toJOML()
        val offset = ctx.clickedFace.normal.toJOMLD().mul(radius)
        level.getShipManagingPos(ctx.clickedPos)?.transform?.let { transform ->
            transform.shipToWorld.transformPosition(position)
            transform.shipToWorldRotation.transform(offset)
        }
        position.add(offset)

        val id = level.shipObjectWorld.allocateShipId(level.dimensionId)
        val transform = vsCore.newShipTransform(position, Vector3d())
        entity.setPhysicsEntityData(VSPhysicsEntity.createBasicSphereData(id, transform, radius, mass = 500.0))
        entity.setPos(position.x, position.y, position.z)
        level.addFreshEntity(entity)
        return super.useOn(ctx)
    }
}
