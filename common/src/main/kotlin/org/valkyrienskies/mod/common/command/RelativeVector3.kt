@file:Suppress("DEPRECATION_ERROR")

package org.valkyrienskies.mod.common.command

import org.valkyrienskies.mod.common.command.arguments.RelativeVector3 as CurrentVector

@Deprecated(
    replaceWith = ReplaceWith("RelativeVector3", "org.valkyrienskies.mod.common.command.arguments.RelativeVector3"),
    message = "Moved to arguments package",
    level = DeprecationLevel.ERROR
)
class RelativeVector3 internal constructor(private val delegate: CurrentVector) {
    fun toEulerRotation(pitch: Double, yaw: Double, roll: Double) = delegate.toEulerRotation(pitch, yaw, roll)

    fun toEulerRotationFromMCEntity(pitch: Double, yaw: Double) = delegate.toEulerRotationFromMCEntity(pitch, yaw)

    fun toVector3d(x: Double, y: Double, z: Double) = delegate.toVector3d(x, y, z)
}
