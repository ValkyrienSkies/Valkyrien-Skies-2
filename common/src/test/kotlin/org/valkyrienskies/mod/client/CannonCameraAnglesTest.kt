package org.valkyrienskies.mod.client

import org.joml.Quaterniond
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.abs

class CannonCameraAnglesTest {
    @Test
    fun `barrel direction and view roll follow tilted hulls and vertical mounts`() {
        for (ship in listOf(Quaterniond(), Quaterniond().rotateY(1.2).rotateX(0.19).rotateZ(0.16),
            Quaterniond().rotateZ(Math.PI))) {
            for (yaw in listOf(-90.0, 0.0, 157.0)) {
                for (pitch in listOf(-105f, -90f, -7f, 0f, 45f, 90f, 107f)) {
                    val angles = CannonCameraAngles.toWorld(ship, yaw, pitch, -32f)
                    val expected = Quaterniond(ship).rotateY(Math.toRadians(-yaw)).rotateX(Math.toRadians(pitch.toDouble()))
                    val actual = Quaterniond().rotationYXZ(Math.toRadians(-angles.yaw.toDouble()),
                        Math.toRadians(angles.pitch.toDouble()), Math.toRadians(angles.roll.toDouble()))
                    assertEquals(1.0, abs(actual.dot(expected)), 1e-10, "$ship at $yaw $pitch")
                }
            }
        }
    }
}
