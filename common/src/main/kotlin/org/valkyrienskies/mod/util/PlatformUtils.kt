package org.valkyrienskies.mod.util

import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.LevelChunk

interface PlatformUtils {
    fun isModLoaded(modid: String): Boolean
    fun getModVersion(modid: String): String

    fun onClientChunkLoad(chunk: LevelChunk)
    fun onClientChunkUnload(chunk: LevelChunk)

    /**
     * Runs [action] with Forge's block snapshot capture off, so the block changes it makes during an item use keep
     * their updates, and returns its result. On Fabric, which has no capture, it just runs [action].
     */
    fun <T> withoutBlockSnapshots(level: Level, action: () -> T): T = action()
}
