package org.valkyrienskies.mod.client

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.AABB
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.Vector3dc
import java.util.function.Supplier
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.mod.common.config.VSGameConfig

object ShipParticleCarry {
    @JvmField var level: Level? = null
    @JvmField var thread: Thread? = null
    @JvmField var state: ShipParticleState? = null
    @JvmField var ship: ClientShip? = null
    @JvmField var toShip: Matrix4dc? = null
    @JvmField var toWorld: Matrix4dc? = null

    @JvmField var colliding: ClientShip? = null
    @JvmField var inShipyard: Boolean = false

    private val point = Vector3d()
    private val local = Vector3d()

    @JvmStatic
    fun active(level: Any?): Boolean = level === this.level && colliding == null && Thread.currentThread() === thread

    /**
     * Runs [collide] at the particle's real position: carried reads are off, ship collision skips the carrying ship,
     * and with [inYard] it is skipped altogether.
     */
    @JvmStatic
    fun <T> collideAtRealPosition(inYard: Boolean, collide: Supplier<T>): T {
        colliding = ship
        inShipyard = inYard
        // Block collision shapes can throw; the carry must come back on.
        try {
            return collide.get()
        } finally {
            colliding = null
            inShipyard = false
        }
    }

    @JvmStatic
    fun inShipCollisionRange(box: AABB): Boolean {
        val maxDist = VSGameConfig.CLIENT.Performance.maxParticleShipCollisionDistance.toDouble()
        val camera = Minecraft.getInstance().gameRenderer.mainCamera
        return maxDist > 0.0 && camera != null && box.center.distanceToSqr(camera.position) <= maxDist * maxDist
    }

    @JvmStatic
    fun offset(): Vector3dc = state!!.offset

    @JvmStatic
    fun boxInWorld(box: AABB): AABB {
        val offset = state!!.offset
        return box.move(offset.x(), offset.y(), offset.z())
    }

    /** Whether [box] overlaps the ship's AABB grown by one block on every side. */
    @JvmStatic
    fun nearHull(box: AABB): Boolean {
        val hull = ship!!.shipAABB ?: return false
        return box.maxX > hull.minX() - 1 && box.minX < hull.maxX() + 1 && box.maxY > hull.minY() - 1 &&
            box.minY < hull.maxY() + 1 && box.maxZ > hull.minZ() - 1 && box.minZ < hull.maxZ() + 1
    }

    /** The ship's block at the ship cell matching world [pos], or the world's block there if that cell is air. */
    @JvmStatic
    fun blockState(pos: BlockPos): BlockState = shipOrWorld(pos, ::blockIn) { it.isAir }

    /** As [blockState], for fluids. */
    @JvmStatic
    fun fluidState(pos: BlockPos): FluidState = shipOrWorld(pos, ::fluidIn) { it.isEmpty }

    private inline fun <T> shipOrWorld(pos: BlockPos, get: (Level, BlockPos) -> T, empty: (T) -> Boolean): T {
        val world = level!!
        val p = point.set(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5).add(state!!.offset)
        val onHull = toShip!!.transformPosition(p, local).let { BlockPos.containing(it.x, it.y, it.z) }
        val hull = ship!!.shipAABB
        val onShip = if (hull != null && onHull.x >= hull.minX() - 1 && onHull.x <= hull.maxX() &&
            onHull.y >= hull.minY() - 1 && onHull.y <= hull.maxY() && onHull.z >= hull.minZ() - 1 && onHull.z <= hull.maxZ()
        ) get(world, onHull) else null
        return if (onShip == null || empty(onShip)) get(world, BlockPos.containing(p.x, p.y, p.z)) else onShip
    }

    private fun blockIn(level: Level, pos: BlockPos): BlockState =
        if (level.isOutsideBuildHeight(pos)) Blocks.VOID_AIR.defaultBlockState() else level.getChunkAt(pos).getBlockState(pos)

    private fun fluidIn(level: Level, pos: BlockPos): FluidState =
        if (level.isOutsideBuildHeight(pos)) Fluids.EMPTY.defaultFluidState() else level.getChunkAt(pos).getFluidState(pos)
}
