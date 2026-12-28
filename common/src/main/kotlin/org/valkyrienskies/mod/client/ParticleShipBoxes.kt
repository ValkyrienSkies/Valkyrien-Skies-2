package org.valkyrienskies.mod.client

import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.util.Mth
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.primitives.AABBdc
import org.valkyrienskies.core.api.ships.LoadedShip
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils

object ParticleShipBoxes {
    private const val FINE_CELL_SIZE = 4.0
    private const val COARSE_CELL_SIZE = 32.0
    private const val MIN_BOXES_FOR_GRID = 32
    private const val MAX_GRID_CELLS = 27

    private var listedLevel: Level? = null
    private var checksThisTick = 0
    private var checksLastTick = 0
    private var boxCount = 0
    // 6 doubles per box, and the ship each box belongs to; both are kept and filled again every engine tick
    private var boxBounds = DoubleArray(6 * 16)
    private var boxShips = arrayOfNulls<LoadedShip>(16)
    private var usesGrid = false
    private val fineGrid = BoxGrid(FINE_CELL_SIZE)
    private val coarseGrid = BoxGrid(COARSE_CELL_SIZE)
    private val boxIndexesOffGrid = IntArrayList()

    @JvmStatic
    fun startEngineTick(level: Level?) {
        // Building the box list costs a pass over the loaded ships, so it is only built when last tick ran at least that many particle checks
        if (level != null && checksLastTick >= level.shipObjectWorld.loadedShips.size) listShipBoxes(level)
    }

    @JvmStatic
    fun endEngineTick() {
        checksLastTick = checksThisTick
        checksThisTick = 0
        listedLevel = null
        boxShips.fill(null, 0, boxCount)
        boxCount = 0
    }

    @JvmStatic
    fun adjustParticleMovementForShips(
        movement: Vec3, particleBox: AABB, level: Level, excludedShip: ShipId?
    ): Vec3 {
        checksThisTick++
        if (level !== listedLevel) {
            return EntityShipCollisionUtils.adjustEntityMovementForShipCollisions(
                null, movement, particleBox, level, excludedShip
            )
        }
        if (boxCount == 0) return movement
        val path = EntityShipCollisionUtils.shipSearchBox(particleBox, movement)
        var shipsOnPath: ArrayList<LoadedShip>? = null
        if (usesGrid) {
            if (!fineGrid.takes(path) || !coarseGrid.takes(path)) {
                return EntityShipCollisionUtils.adjustEntityMovementForShipCollisions(
                    null, movement, particleBox, level, excludedShip
                )
            }
            shipsOnPath = coarseGrid.addShipsOnPath(fineGrid.addShipsOnPath(null, path), path)
            for (i in 0 until boxIndexesOffGrid.size) {
                shipsOnPath = addShipIfOnPath(shipsOnPath, path, boxIndexesOffGrid.getInt(i))
            }
        } else {
            for (boxIndex in 0 until boxCount) shipsOnPath = addShipIfOnPath(shipsOnPath, path, boxIndex)
        }
        val ships = shipsOnPath ?: return movement
        return EntityShipCollisionUtils.adjustEntityMovementForShipCollisions(
            null, movement, particleBox, level, excludedShip, ships
        )
    }

    private fun addShipIfOnPath(ships: ArrayList<LoadedShip>?, path: AABB, boxIndex: Int): ArrayList<LoadedShip>? {
        val first = boxIndex * 6
        if (!path.intersects(
                boxBounds[first], boxBounds[first + 1], boxBounds[first + 2],
                boxBounds[first + 3], boxBounds[first + 4], boxBounds[first + 5]
            )
        ) return ships
        val found = ships ?: ArrayList(2)
        val ship = boxShips[boxIndex]!!
        if (ship !in found) found.add(ship)
        return found
    }

    private fun listShipBoxes(level: Level) {
        listedLevel = level
        val dimension = level.dimensionId
        for (ship in level.shipObjectWorld.loadedShips) {
            if (ship.chunkClaimDimension != dimension) continue
            val pieces = level.allShips.getSplitPieces(ship.id)
            if (pieces.isEmpty()) addBox(ship, ship.worldAABB) else for (piece in pieces) addBox(ship, piece.worldBounds)
        }
        usesGrid = boxCount >= MIN_BOXES_FOR_GRID
        if (!usesGrid) return
        fineGrid.clear()
        coarseGrid.clear()
        boxIndexesOffGrid.clear()
        for (boxIndex in 0 until boxCount) {
            if (!fineGrid.add(boxIndex) && !coarseGrid.add(boxIndex)) boxIndexesOffGrid.add(boxIndex)
        }
    }

    private fun addBox(ship: LoadedShip, box: AABBdc) {
        if (boxCount == boxShips.size) {
            boxShips = boxShips.copyOf(boxCount * 2)
            boxBounds = boxBounds.copyOf(boxCount * 12)
        }
        val first = boxCount * 6
        boxBounds[first] = box.minX()
        boxBounds[first + 1] = box.minY()
        boxBounds[first + 2] = box.minZ()
        boxBounds[first + 3] = box.maxX()
        boxBounds[first + 4] = box.maxY()
        boxBounds[first + 5] = box.maxZ()
        boxShips[boxCount++] = ship
    }

    private class BoxGrid(private val cellSize: Double) {
        private val boxIndexesByCell = Long2ObjectOpenHashMap<IntArrayList>()

        fun clear() = boxIndexesByCell.clear()

        fun takes(path: AABB) = takes(path.minX, path.minY, path.minZ, path.maxX, path.maxY, path.maxZ)

        private fun takes(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double) =
            (cell(maxX) - cell(minX) + 1L) * (cell(maxY) - cell(minY) + 1L) * (cell(maxZ) - cell(minZ) + 1L) <= MAX_GRID_CELLS

        fun add(boxIndex: Int): Boolean {
            val first = boxIndex * 6
            val minX = boxBounds[first]
            val minY = boxBounds[first + 1]
            val minZ = boxBounds[first + 2]
            val maxX = boxBounds[first + 3]
            val maxY = boxBounds[first + 4]
            val maxZ = boxBounds[first + 5]
            if (!takes(minX, minY, minZ, maxX, maxY, maxZ)) return false
            for (x in cell(minX)..cell(maxX)) {
                for (y in cell(minY)..cell(maxY)) {
                    for (z in cell(minZ)..cell(maxZ)) {
                        var boxIndexes = boxIndexesByCell.get(BlockPos.asLong(x, y, z))
                        if (boxIndexes == null) {
                            boxIndexes = IntArrayList()
                            boxIndexesByCell.put(BlockPos.asLong(x, y, z), boxIndexes)
                        }
                        boxIndexes.add(boxIndex)
                    }
                }
            }
            return true
        }

        fun addShipsOnPath(ships: ArrayList<LoadedShip>?, path: AABB): ArrayList<LoadedShip>? {
            var shipsOnPath = ships
            for (x in cell(path.minX)..cell(path.maxX)) {
                for (y in cell(path.minY)..cell(path.maxY)) {
                    for (z in cell(path.minZ)..cell(path.maxZ)) {
                        val boxIndexes = boxIndexesByCell.get(BlockPos.asLong(x, y, z)) ?: continue
                        for (i in 0 until boxIndexes.size) {
                            shipsOnPath = addShipIfOnPath(shipsOnPath, path, boxIndexes.getInt(i))
                        }
                    }
                }
            }
            return shipsOnPath
        }

        private fun cell(coordinate: Double) = Mth.floor(coordinate / cellSize)
    }
}
