package org.valkyrienskies.mod.util

import net.minecraft.world.level.Level

interface PlatformUtils {
    fun isModLoaded(modid: String): Boolean
    fun getModVersion(modid: String): String

    fun <T> withoutBlockSnapshots(level: Level, action: () -> T): T = action()
}
