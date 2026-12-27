package org.valkyrienskies.mod.common.assembly

import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ChunkPos
import org.joml.Vector3d
import org.valkyrienskies.core.api.physics.blockstates.BoxesBlockShape
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.core.util.datastructures.DenseBlockPosSet
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.assembly.ShipAssembler.AssembleContext
import org.valkyrienskies.mod.common.debug.ShipDebugService
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.executeIf
import org.valkyrienskies.mod.common.getShipManagingPos
import org.valkyrienskies.mod.common.isChunkLoadedForVS
import org.valkyrienskies.mod.common.isTickingChunk
import org.valkyrienskies.mod.common.networking.PacketRestartChunkUpdates
import org.valkyrienskies.mod.common.networking.PacketStopChunkUpdates
import org.valkyrienskies.mod.common.networking.sendRestartChunkUpdates
import org.valkyrienskies.mod.common.networking.sendStopChunkUpdates
import org.valkyrienskies.mod.common.playerWrapper
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.toJOML
import org.valkyrienskies.mod.common.util.toJOMLD
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.util.relocateBlock
import org.valkyrienskies.mod.util.updateBlock

@OptIn(GameTickOnly::class, PhysTickOnly::class)
internal fun AssembleContext.finishPlayerAssembly(level: ServerLevel, blocks: Iterable<BlockPos>, player: Player?) {
    val offset = BlockPos.containing(toCenter.x - fromCenter.x, toCenter.y - fromCenter.y, toCenter.z - fromCenter.z)
    val collides = blocks.any { pos ->
        val state = level.getBlockState(pos.offset(offset))
        if (state.isAir) return@any false
        val type = BlockStateInfo.get(state)?.second ?: return@any false
        val shape = vsCore.blockTypes.getState(type)?.solidState?.shape ?: return@any false
        shape !is BoxesBlockShape || shape.positiveBoxes.isNotEmpty() || shape.collisionPoints.isNotEmpty()
    }
    if (collides) {
        player?.sendSystemMessage(Component.translatable("command.valkyrienskies.shipify.success_one", ship.slug))
    } else {
        ship.isStatic = true
        player?.sendSystemMessage(Component.translatable("command.valkyrienskies.shipify.no_collision", ship.slug)
            .withStyle(ChatFormatting.YELLOW))
    }
}

fun createNewShipWithBlocks(
    centerBlock: BlockPos, blocks: DenseBlockPosSet, level: ServerLevel
): ServerShip = assembleClassic(centerBlock, blocks, level).ship

internal fun assembleClassic(
    centerBlock: BlockPos, blocks: DenseBlockPosSet, level: ServerLevel
): AssembleContext {
    if (blocks.isEmpty()) throw IllegalArgumentException()

    val ship = level.shipObjectWorld.createNewShipAtBlock(centerBlock.toJOML(), false, 1.0, level.dimensionId)
    ShipDebugService.markCreated(level.server, ship, null)

    val shipChunkX = ship.chunkClaim.xMiddle
    val shipChunkZ = ship.chunkClaim.zMiddle

    val worldChunkX = centerBlock.x shr 4
    val worldChunkZ = centerBlock.z shr 4

    val deltaX = worldChunkX - shipChunkX
    val deltaZ = worldChunkZ - shipChunkZ
    val destination = centerBlock.offset(-deltaX shl 4, 0, -deltaZ shl 4)
    (ship as VsiServerShip).setAttachmentBeforeLoad(
        ShipModelOffset.forMove(level.getShipManagingPos(centerBlock), centerBlock, destination)
    )

    val chunksToBeUpdated = mutableMapOf<ChunkPos, Pair<ChunkPos, ChunkPos>>()
    blocks.forEachChunk { x, _, z, _ ->
        val sourcePos = ChunkPos(x, z)
        val destPos = ChunkPos(x - deltaX, z - deltaZ)
        chunksToBeUpdated[sourcePos] = Pair(sourcePos, destPos)
    }
    val chunkPairs = chunksToBeUpdated.values.toList()
    val chunkPoses = chunkPairs.flatMap { it.toList() }
    val chunkPosesJOML = chunkPoses.map { it.toJOML() }

    // Send a list of all the chunks that we plan on updating to players, so that they
    // defer all updates until assembly is finished

    level.players().forEach { player ->
        with(vsCore.simplePacketNetworking) {
            sendStopChunkUpdates(chunkPosesJOML, player.playerWrapper)
        }
    }

    // Use relocateBlock to copy all the blocks into the ship
    blocks.forEachChunk { chunkX, chunkY, chunkZ, chunk ->
        val sourceChunk = level.getChunk(chunkX, chunkZ)
        val destChunk = level.getChunk(chunkX - deltaX, chunkZ - deltaZ)

        chunk.forEach { x, y, z ->
            val fromPos = BlockPos((sourceChunk.pos.x shl 4) + x, (chunkY shl 4) + y, (sourceChunk.pos.z shl 4) + z)
            val toPos = BlockPos((destChunk.pos.x shl 4) + x, (chunkY shl 4) + y, (destChunk.pos.z shl 4) + z)

            relocateBlock(sourceChunk, fromPos, destChunk, toPos, false, ship)
        }
    }

    // Use updateBlock to update blocks after copying
    blocks.forEachChunk { chunkX, chunkY, chunkZ, chunk ->
        val sourceChunk = level.getChunk(chunkX, chunkZ)
        val destChunk = level.getChunk(chunkX - deltaX, chunkZ - deltaZ)

        chunk.forEach { x, y, z ->
            val fromPos = BlockPos((sourceChunk.pos.x shl 4) + x, (chunkY shl 4) + y, (sourceChunk.pos.z shl 4) + z)
            val toPos = BlockPos((destChunk.pos.x shl 4) + x, (chunkY shl 4) + y, (destChunk.pos.z shl 4) + z)

            updateBlock(destChunk.level, fromPos, toPos, destChunk.getBlockState(toPos))
        }
    }

    // Calculate the position of the block that the player clicked after it has been assembled
    val centerInShip = Vector3d(
        ((shipChunkX shl 4) + (centerBlock.x and 15)).toDouble(),
        centerBlock.y.toDouble(),
        ((shipChunkZ shl 4) + (centerBlock.z and 15)).toDouble()
    ).add(0.5, 0.5, 0.5)

    // The ship's position has shifted from the center block since we assembled the ship, compensate for that
    val centerBlockPosInWorld = ship.inertiaData.centerOfMass.sub(centerInShip, Vector3d())
        .add(ship.transform.positionInWorld)

    // Put the ship into the compensated position, so that all the assembled blocks stay in the same place
    ship.unsafeSetTransform(ship.transform.toBuilder().position(centerBlockPosInWorld).build())


    level.server.executeIf(
            // This condition will return true if all modified chunks have been both loaded AND
            // chunk update packets were sent to players
            { chunkPoses.all(level::isChunkLoadedForVS) }
        ) {
        with(vsCore.simplePacketNetworking) {
            // Once all the chunk updates are sent to players, we can tell them to restart chunk updates
            level.players().forEach { player ->
                sendRestartChunkUpdates(chunkPosesJOML, player.playerWrapper)
            }
        }
    }

    return AssembleContext(ship, centerBlock.toJOMLD().add(0.5, 0.5, 0.5), centerInShip)
}
