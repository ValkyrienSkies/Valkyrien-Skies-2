package org.valkyrienskies.mod.fabric.gametest

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.SpawnPlacements
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.NaturalSpawner
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.PatrolSpawner
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.mod.common.assembly.ShipAssembler
import org.valkyrienskies.mod.common.getShipsIntersecting
import org.valkyrienskies.mod.common.shipObjectWorld

/**
 * Checks that spawn paths which pick their spot by reading world blocks also see ship blocks occupying the same space.
 *
 * Each test lays a stone floor, assembles a 3x3x3 stone cube standing on it into a static ship, then asks a spawn check
 * about two spots on the floor: one inside the cube (the ship's blocks are there, the world's are air) and one in the
 * open. The open spot proves the check would otherwise pass, so a rejection inside the cube is due to the ship.
 */
@OptIn(GameTickOnly::class)
class ShipSpawnObstructionGameTest : FabricGameTest {

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    fun spawnPositionCheckSeesShips(helper: GameTestHelper) = withShip(helper) {
        val level = helper.level
        helper.assertFalse(
            NaturalSpawner.isSpawnPositionOk(SpawnPlacements.Type.ON_GROUND, level, abs(INSIDE), EntityType.ZOMBIE),
            "isSpawnPositionOk allowed a zombie inside a ship"
        )
        helper.assertTrue(
            NaturalSpawner.isSpawnPositionOk(SpawnPlacements.Type.ON_GROUND, level, abs(OPEN), EntityType.ZOMBIE),
            "isSpawnPositionOk refused a zombie in the open"
        )
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    fun ironGolemObstructionSeesShips(helper: GameTestHelper) = withShip(helper) {
        val level = helper.level
        val golem = EntityType.IRON_GOLEM.create(level)!!

        golem.moveTo(abs(INSIDE).bottomCenter())
        helper.assertFalse(golem.checkSpawnObstruction(level), "Iron golem allowed to spawn inside a ship")

        golem.moveTo(abs(OPEN).bottomCenter())
        helper.assertTrue(golem.checkSpawnObstruction(level), "Iron golem refused in the open")
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    fun patrolMemberSeesShips(helper: GameTestHelper) = withShip(helper) {
        val level = helper.level
        val spawner = PatrolSpawner()

        helper.assertFalse(
            spawnPatrolMember(spawner, level, abs(INSIDE)),
            "Patrol member spawned inside a ship"
        )
        helper.assertEntityNotPresent(EntityType.PILLAGER)

        helper.assertTrue(
            spawnPatrolMember(spawner, level, abs(OPEN)),
            "Patrol member refused in the open"
        )
        helper.assertEntityPresent(EntityType.PILLAGER, OPEN)
    }

    private fun withShip(helper: GameTestHelper, check: GameTestHelper.() -> Unit) {
        val level = helper.level
        for (x in 0 until SIZE) for (z in 0 until SIZE) {
            helper.setBlock(BlockPos(x, FLOOR_Y, z), Blocks.STONE)
        }
        val cube = HashSet<BlockPos>()
        for (x in 0 until 3) for (y in 0 until 3) for (z in 0 until 3) {
            val rel = CUBE_MIN.offset(x, y, z)
            helper.setBlock(rel, Blocks.STONE)
            cube += helper.absolutePos(rel)
        }

        val ship = ShipAssembler.assembleToShip(level, cube)
        ship.isStatic = true

        // Assembly moves the cube's blocks into the shipyard, so the world now has air where the ship sits.
        helper.assertBlockPresent(Blocks.AIR, INSIDE)

        // Let the ship's world bounds settle before asking spawn checks about it.
        helper.runAfterDelay(SETTLE_TICKS) {
            val shipChunks = loadShipChunks(level, ship)
            try {
                helper.assertTrue(
                    level.shipsCovering(helper.absolutePos(INSIDE)),
                    "Assembled ship does not cover the cube's position"
                )
                helper.check()
            } finally {
                shipChunks.forEach { level.setChunkForced(it.x, it.z, false) }
                level.shipObjectWorld.deleteShip(ship)
            }
            helper.succeed()
        }
    }

    // In play, spawns only happen near players and ships near players have their shipyard chunks loaded. The test
    // server has no players, so without this the shipyard chunks unload and collision checks there read as empty.
    private fun loadShipChunks(level: ServerLevel, ship: ServerShip): List<ChunkPos> {
        val bounds = checkNotNull(ship.shipAABB) { "Assembled ship has no blocks" }
        val chunks = ArrayList<ChunkPos>()
        for (cx in (bounds.minX() shr 4)..((bounds.maxX() - 1) shr 4)) {
            for (cz in (bounds.minZ() shr 4)..((bounds.maxZ() - 1) shr 4)) {
                level.setChunkForced(cx, cz, true)
                level.getChunk(cx, cz)
                chunks += ChunkPos(cx, cz)
            }
        }
        return chunks
    }

    private fun ServerLevel.shipsCovering(pos: BlockPos): Boolean =
        getShipsIntersecting(AABB(pos)).any()

    private fun GameTestHelper.abs(rel: BlockPos): BlockPos = absolutePos(rel)

    private fun BlockPos.bottomCenter(): Vec3 = Vec3.atBottomCenterOf(this)

    // PatrolSpawner.spawnPatrolMember is private. Game tests only run in the dev environment, where names are mojmap.
    private fun spawnPatrolMember(spawner: PatrolSpawner, level: ServerLevel, pos: BlockPos): Boolean {
        val method = PatrolSpawner::class.java.getDeclaredMethod(
            "spawnPatrolMember",
            ServerLevel::class.java, BlockPos::class.java, RandomSource::class.java, Boolean::class.javaPrimitiveType
        )
        method.isAccessible = true
        return method.invoke(spawner, level, pos, RandomSource.create(0L), false) as Boolean
    }

    private companion object {
        const val SIZE = 8
        const val FLOOR_Y = 1
        const val SETTLE_TICKS = 5L

        // The cube stands on the floor; INSIDE is its centre column at floor level + 1, OPEN is clear sky two blocks
        // beyond its edge, far enough that even an iron golem's box (1.4 wide) misses the ship.
        val CUBE_MIN: BlockPos = BlockPos(1, FLOOR_Y + 1, 1)
        val INSIDE: BlockPos = BlockPos(2, FLOOR_Y + 1, 2)
        val OPEN: BlockPos = BlockPos(6, FLOOR_Y + 1, 6)
    }
}
