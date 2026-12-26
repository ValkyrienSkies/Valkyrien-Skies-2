package org.valkyrienskies.mod.platform

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.level.chunk.LevelChunk
import org.valkyrienskies.mod.util.PlatformUtils

class PlatformUtilsImpl: PlatformUtils {
    override fun isModLoaded(modid: String): Boolean {
        return FabricLoader.getInstance().isModLoaded(modid)
    }

    override fun getModVersion(modid: String): String {
        if (!FabricLoader.getInstance().isModLoaded(modid)) {
            return "null"
        }
        return FabricLoader.getInstance().getModContainer(modid).get().metadata.version.toString()
    }

    override fun onClientChunkLoad(chunk: LevelChunk) {
        ClientChunkEvents.CHUNK_LOAD.invoker().onChunkLoad(chunk.level as ClientLevel, chunk)
    }

    override fun onClientChunkUnload(chunk: LevelChunk) {
        ClientChunkEvents.CHUNK_UNLOAD.invoker().onChunkUnload(chunk.level as ClientLevel, chunk)
    }
}
