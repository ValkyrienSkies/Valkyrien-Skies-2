package org.valkyrienskies.mod.platform

import net.minecraft.world.level.Level
import net.minecraftforge.fml.ModList
import org.valkyrienskies.mod.util.PlatformUtils

class PlatformUtilsImpl: PlatformUtils {
    override fun isModLoaded(modid: String): Boolean {
        return ModList.get().isLoaded(modid)
    }

    override fun getModVersion(modid: String): String {
        if (!ModList.get().isLoaded(modid)) {
            return "null"
        }
        return ModList.get().getModFileById(modid).versionString()
    }

    // Forge captures the block changes made while an item is used, and drops their updates unless the use consumes the action
    override fun <T> withoutBlockSnapshots(level: Level, action: () -> T): T {
        val capturing = level.captureBlockSnapshots
        level.captureBlockSnapshots = false
        try {
            return action()
        } finally {
            level.captureBlockSnapshots = capturing
        }
    }
}
