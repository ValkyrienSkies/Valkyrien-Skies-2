package org.valkyrienskies.mod.common.util

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunkSection
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.mod.common.world.ChunkManagement

@JvmOverloads
@OptIn(GameTickOnly::class)
internal fun collectShipBlocks(
    level: ServerLevel, ship: LoadedServerShip, assemblyBounds: AABBic? = null
): Set<BlockPos>? = collectShipSections(level, ship, assemblyBounds)?.collectBlocks()

internal class ShipBlockSection(val x: Int, val y: Int, val z: Int, val section: LevelChunkSection)

@OptIn(GameTickOnly::class)
internal fun collectShipSections(
    level: ServerLevel, ship: LoadedServerShip, assemblyBounds: AABBic?
): List<ShipBlockSection>? {
    val sections = ArrayList<ShipBlockSection>()
    var missingChunk = false
    ship.activeChunksSet.forEach { cx, cz ->
        val chunk = level.chunkSource.getChunkNow(cx, cz)
        if (chunk == null) {
            if (ChunkManagement.columnMayContainShipBlocks(cx, cz, assemblyBounds)) missingChunk = true
            return@forEach
        }
        for (sectionIndex in chunk.sections.indices) {
            val section = chunk.sections[sectionIndex]
            if (section.hasOnlyAir()) continue
            val baseY = chunk.getSectionYFromSectionIndex(sectionIndex) shl 4
            sections.add(ShipBlockSection(cx shl 4, baseY, cz shl 4, section))
        }
    }
    return if (missingChunk) null else sections
}

internal inline fun List<ShipBlockSection>.forEachBlock(includeLight: Boolean, action: (Int, Int, Int) -> Unit) {
    for (region in this) {
        for (x in 0..15) for (y in 0..15) for (z in 0..15) {
            val state = region.section.getBlockState(x, y, z)
            if (!state.isAir && (includeLight || !state.`is`(Blocks.LIGHT))) {
                action(region.x + x, region.y + y, region.z + z)
            }
        }
    }
}

internal fun List<ShipBlockSection>.collectBlocks(includeLight: Boolean = true): Set<BlockPos> {
    val blocks = HashSet<BlockPos>()
    forEachBlock(includeLight) { x, y, z -> blocks.add(BlockPos(x, y, z)) }
    return blocks
}
