package org.valkyrienskies.mod.client

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.phys.AABB
import org.joml.Matrix4dc
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.Vector3dc
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.api.ships.ShipPhysicalPiece
import org.valkyrienskies.mod.common.ShipEffectLocations
import org.valkyrienskies.mod.common.fluid.FluidTopologyClientCache
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.getShipsIntersecting
import org.valkyrienskies.mod.common.shipObjectWorld

object ShipParticlePlacement {

    @JvmStatic
    fun piece(pieces: List<ShipPhysicalPiece>, x: Double, y: Double, z: Double): ShipPhysicalPiece? =
        ShipEffectLocations.point(pieces, x, y, z, Minecraft.getInstance().gameRenderer.mainCamera.position)

    @JvmStatic
    fun upright(frame: Matrix4dc, v: Vector3d): Vector3d {
        val turn = frame.getNormalizedRotation(Quaterniond())
        val up = turn.transform(Vector3d(0.0, 1.0, 0.0))
        return Quaterniond().rotationTo(up.x, up.y, up.z, 0.0, 1.0, 0.0).mul(turn).transform(v)
    }

    /**
     * The piece holding spawn point [home], else the one keeping hull point [onShip] nearest ([x], [y], [z]).
     * Null when the ship has no portal pieces.
     */
    @JvmStatic
    fun pieceAt(
        level: ClientLevel, ship: ClientShip, home: Vector3dc, onShip: Vector3dc, x: Double, y: Double, z: Double
    ): ShipPhysicalPiece? {
        val pieces = level.allShips.getSplitPieces(ship.id)
        if (pieces.isEmpty()) return null
        piece(pieces, home.x(), home.y(), home.z())?.let { return it }
        val hullPoint = Vector3d()
        return pieces.minByOrNull { it.shipToWorld.transformPosition(hullPoint.set(onShip)).distanceSquared(x, y, z) }
    }

    /** The ship's velocity at ship point [local], in blocks per tick: v + ω × r. With a [piece] (a part of the ship moving on its own transform), it is turned to that piece's orientation. */
    @JvmStatic
    fun velocity(ship: ClientShip, piece: ShipPhysicalPiece?, local: Vector3dc, dest: Vector3d): Vector3d {
        ship.shipToWorld.transformPosition(dest.set(local)).sub(ship.transform.positionInWorld)
            .cross(ship.angularVelocity).negate().add(ship.velocity).mul(0.05)
        if (piece != null) {
            piece.shipToWorld.transformDirection(ship.worldToShip.transformDirection(dest))
        }
        return dest
    }

    @JvmStatic
    fun shipUnder(level: ClientLevel, except: ClientShip?, x: Double, y: Double, z: Double): ClientShip? {
        for (ship in level.getShipsIntersecting(AABB(x, y, z, x, y, z).inflate(0.1).expandTowards(0.0, -0.1, 0.0))) {
            if (ship === except || ship !is ClientShip) continue
            val below = ship.worldToShip.transformPosition(Vector3d(x, y - 0.1, z))
            val pos = BlockPos.containing(below.x, below.y, below.z)
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty) return ship
        }
        return null
    }

    /**
     * How much of the ship's wind reaches the particle at ship point [local], from 0 to 1: 0 if the ship barely moves
     * there or the point is in held air (a sealed interior or an open container), else 1 minus its shelter.
     */
    @JvmStatic
    fun openAir(level: ClientLevel, ship: ClientShip, toShip: Matrix4dc, local: Vector3dc, velocity: Vector3dc): Double {
        if (!(velocity.lengthSquared() >= 1e-8) || heldAir(level, ship, local)) return 0.0
        return 1.0 - ShipParticleShelter.at(level, ship, toShip, local, velocity)
    }

    private fun heldAir(level: ClientLevel, ship: ClientShip, local: Vector3dc): Boolean {
        val topology = FluidTopologyClientCache.get(level.shipObjectWorld, ship.id) ?: return false
        // By whole voxel, as particles can spawn inside their block's shape
        val voxel = topology.get(Mth.floor(local.x()), Mth.floor(local.y()), Mth.floor(local.z())) ?: return false
        return voxel.sealedInterior || voxel.openContainer && !voxel.openContainerBoundary
    }
}
