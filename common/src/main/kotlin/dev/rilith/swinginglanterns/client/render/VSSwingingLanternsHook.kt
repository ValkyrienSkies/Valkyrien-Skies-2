package dev.rilith.swinginglanterns.client.render

import dev.rilith.swinginglanterns.client.util.LanternBodyProfile
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import org.joml.Vector3d
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.core.api.ships.properties.ShipTransform
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.util.toMinecraft
import org.valkyrienskies.mod.compat.swinging_lanterns.VSPoseTransform

/**
 * It's not ideal that this is in a "fake" package so to speak,
 * but I couldn't find any way around calling the package-private
 * methods and I didn't want to spam out a ton of reflection.
 * At least this way we can see if stuff is broken at compile time.
 */
object VSSwingingLanternsHook {

    fun applyMovingFrame(
        stateObject: Any?, // LanternCollisionPhysics.State is package-private so the mixin can't pass it in directly
        world: Level?,
        pos: BlockPos?,
        body: LanternBodyProfile?,
        chainCount: Int,
        renderTimeTicks: Double,
        partialTick: Float
    ): Boolean {
        if ((stateObject !is LanternCollisionPhysics.State) || world == null || pos == null || body == null) {
            return false
        }

        val ship = world.getShipManagingPos(pos) ?: return false

        val localX = body.pivotX(pos.x)
        val localY = body.pivotY(pos.y, chainCount)
        val localZ = body.pivotZ(pos.z)
        val frame = sample(ship, localX, localY, localZ)

        LanternCollisionPhysics.setMovingFrame(
            stateObject,
            renderTimeTicks,
            frame.worldPosition.x, frame.worldPosition.y, frame.worldPosition.z,
            frame.localVelocity.x, frame.localVelocity.y, frame.localVelocity.z,
            frame.localGravityDown.x, frame.localGravityDown.y, frame.localGravityDown.z
        )
        LanternCollisionPhysics.setMovingFrameContext(stateObject, null, world, -1, partialTick)
        LanternCollisionPhysics.setMovingFrameSpin(
            stateObject, frame.localSpin.x, frame.localSpin.y, frame.localSpin.z
        )
        LanternCollisionPhysics.setMovingFrameTransform(stateObject, VSPoseTransform(ship.transform))
        return true
    }

    private fun sample(ship: Ship, localX: Double, localY: Double, localZ: Double): Frame {
        val pose = ship.transform
        val worldPosition = pose.shipToWorld.transformPosition(localX, localY, localZ, Vector3d())
            .toMinecraft()

        return Frame(
            worldPosition,
            readLocalVelocity(ship, localX, localY, localZ),
            readLocalSpin(ship),
            readLocalGravity(pose)
        )
    }

    private fun readLocalGravity(pose: ShipTransform): Vec3 {
        var down = Vector3d(0.0, -1.0, 0.0)

        pose.shipToWorldRotation.transformInverse(down)

        val length = down.length()
        if (length > 1.0E-6) {
            down = down.mul(1.0 / length)
        }

        return down.toMinecraft()
    }

    private fun readLocalSpin(ship: Ship): Vec3 {
        val spin = Vector3d(ship.angularVelocity)
        if (spin.x == 0.0 && spin.y == 0.0 && spin.z == 0.0) {
            return Vec3.ZERO
        }

        // rad/s to rad/t
        spin.mul(0.05)

        ship.transform.shipToWorldRotation.transformInverse(spin)

        return Vec3(spin.x, spin.y, spin.z)
    }

    private fun readLocalVelocity(
        ship: Ship,
        localX: Double,
        localY: Double,
        localZ: Double
    ): Vec3 {
        val shipToWorld = ship.shipToWorld
        val worldToShip = ship.worldToShip

        // both world space
        val worldPoint = shipToWorld.transformPosition(Vector3d(localX, localY, localZ))
        val worldCom = Vector3d(ship.transform.position)

        // offset from the pos to the com
        val r = worldPoint.sub(worldCom, Vector3d())

        // Add rotational velocity to linear velocity
        val velocity = Vector3d(ship.omega).cross(r).add(ship.velocity)

        // m/s to m/t
        velocity.mul(0.05)

        worldToShip.transformDirection(velocity)

        return Vec3(velocity.x, velocity.y, velocity.z)
    }

    @JvmRecord
    private data class Frame(
        val worldPosition: Vec3,
        val localVelocity: Vec3,
        val localSpin: Vec3,
        val localGravityDown: Vec3
    )
}
