package org.valkyrienskies.mod.common.entity.handling

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.projectile.AbstractArrow
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.vehicle.MinecartFurnace
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.util.component1
import org.valkyrienskies.core.util.component2
import org.valkyrienskies.core.util.component3
import org.valkyrienskies.mod.common.getShipManaging
import org.valkyrienskies.mod.common.isBlockInShipyard
import org.valkyrienskies.mod.common.toWorldCoordinates
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toMinecraft
import org.valkyrienskies.mod.mixinducks.feature.thrown_velocity.ProjectileLaunch
import kotlin.math.atan2
import kotlin.math.sqrt

object WorldEntityHandler : VSEntityHandler {
    override fun freshEntityInShipyard(entity: Entity, ship: Ship) {
        moveEntityFromShipyardToWorld(entity, ship)
        if (entity !is Projectile && entity.deltaMovement.y <= 0.0) {
            entity.setOnGround(EntityShipCollisionUtils.findSupportingShip(entity) != null)
        }
    }

    override fun entityRemovedFromShipyard(entity: Entity, ship: Ship) {
        // Do nothing
    }

    override fun <T : Entity> applyRenderTransform(
        ship: ClientShip, entity: T, entityRenderer: EntityRenderer<T>,
        x: Double, y: Double, z: Double,
        rotationYaw: Float, partialTicks: Float,
        matrixStack: PoseStack, buffer: MultiBufferSource, packedLight: Int
    ) {
        val offset = entityRenderer.getRenderOffset(entity, partialTicks)
        matrixStack.translate(x + offset.x, y + offset.y, z + offset.z)
    }

    override fun positionSetFromVehicle(self: Entity, vehicle: Entity, x: Double, y: Double, z: Double) {
        if (self.level().isBlockInShipyard(vehicle.position()) && vehicle.getShipManaging() == null) {
            // No ship owns the vehicle's place in the shipyard. On the server that means the ship is gone, so the
            // rider is put off rather than left in the shipyard. On a client it can also mean the ship hasn't arrived
            // yet: after a ship changes dimension, a seat on it reaches the client before the ship does. Dismounting
            // there would desync the client, as the server still has the rider seated and so never tells it to mount
            // again. Leave the rider where it is, and leave dismounting to the server.
            if (!self.level().isClientSide) {
                self.stopRiding()
            }
            return
        }
        val (wx, wy, wz) = self.level().toWorldCoordinates(x, y, z)
        self.setPos(wx, wy, wz)
    }

    override fun getTeleportPos(self: Entity, pos: Vector3d): Vector3d {
        return self.level().toWorldCoordinates(pos)
    }

    override fun applyRenderOnMountedEntity(
        ship: ClientShip, self: Entity, passenger: Entity, partialTicks: Float, matrixStack: PoseStack
    ) {
    }

    fun moveEntityFromShipyardToWorld(entity: Entity, ship: Ship) =
        moveEntityFromShipyardToWorld(entity, ship, entity.x, entity.y, entity.z)

    fun moveEntityFromShipyardToWorld(
        entity: Entity, ship: Ship, entityX: Double, entityY: Double, entityZ: Double
    ) {
        val newPos = ship.shipToWorld.transformPosition(Vector3d(entityX, entityY, entityZ))
        entity.setPos(newPos.x, newPos.y, newPos.z)
        entity.xo = entity.x
        entity.yo = entity.y
        entity.zo = entity.z

        val entityVelocity = ship.transform.shipToWorldRotation.transform(entity.deltaMovement.toJOML())

        entity.deltaMovement = entityVelocity.toMinecraft()
        if (entity is MinecartFurnace) {
            val push = ship.transform.shipToWorldRotation.transform(Vector3d(entity.xPush, 0.0, entity.zPush))
            entity.xPush = push.x
            entity.zPush = push.z
        }
        if (entity is Projectile) {
            (entity as ProjectileLaunch).`vs$launchFromShip`(ship)
        } else {
            (entity as IEntityDraggingInformationProvider).`vs$dragImmediately`(ship)
        }

        val direction : Vector3d
        val yaw : Double
        val pitch : Double

        if (entity is AbstractArrow) {
            direction = entity.deltaMovement.toJOML()
            yaw = atan2(direction.x, direction.z)
            pitch = atan2(direction.y, sqrt((direction.x * direction.x) + (direction.z * direction.z)))
        } else {
            direction = ship.shipToWorld.transformDirection(entity.lookAngle.toJOML())
            yaw = atan2(-direction.x, direction.z)
            pitch = atan2(-direction.y, sqrt((direction.x * direction.x) + (direction.z * direction.z)))
        }

        entity.yRot = (yaw * (180 / Math.PI)).toFloat()
        entity.xRot = (pitch * (180 / Math.PI)).toFloat()
        entity.yRotO = entity.yRot
        entity.xRotO = entity.xRot

        if (entity is AbstractHurtingProjectile) {
            ProjectileUtil.rotateTowardsMovement(entity, 1.0f)
        }
    }
}
