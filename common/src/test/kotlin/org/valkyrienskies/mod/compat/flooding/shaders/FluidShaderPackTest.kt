package org.valkyrienskies.mod.compat.flooding.shaders

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.compat.flooding.shaders.iterationrp.IterationRpFluidCompat

class FluidShaderPackTest {
    @Test
    fun `shader options identify renamed and unpacked packs`() {
        val name = "renamed.zip"
        assertEquals(FluidShaderPack.COMPLEMENTARY, FluidShaderPack.identify(name,
            mapOf("profile.COMPLEMENTARY" to "", "option.SHADER_STYLE" to "")))
        assertEquals(FluidShaderPack.BSL, FluidShaderPack.identify(name, mapOf("option.ABOUT" to "BSL v10.1.8")))
        assertEquals(FluidShaderPack.BLISS,
            FluidShaderPack.identify(name, mapOf("profile.SHADER_VERSION_LABEL" to "Bliss V2.1.2")))
        assertEquals(FluidShaderPack.PHOTON, FluidShaderPack.identify(name,
            mapOf("screen.photonics_sharp" to "", "option.PHOTONICS_LIGHTING_MODE" to "")))
    }

    @Test
    fun `derivative uses the pack information with or without formatting codes`() {
        val info = mapOf("screen.INFO" to "§4§l§oDerivative Shaders", "screen.INFO.comment" to "§lDerivative by |")
        assertEquals(FluidShaderPack.DERIVATIVE, FluidShaderPack.identify("river.zip", info))
        assertEquals(FluidShaderPack.DERIVATIVE, FluidShaderPack.identify(null,
            mapOf("screen.INFO" to "Derivative Shaders", "screen.INFO.comment" to "Derivative by |")))
        assertEquals(FluidShaderPack.NONE, FluidShaderPack.identify("other.zip",
            mapOf("screen.INFO" to "Inspired by Derivative Shaders")))
    }

    @Test
    fun `iteration fog needs the water march and the matching lighting pass`() {
        val source = "vec3 UnderwaterVolumetricFog() {\n" +
            "vec3 result = vec3(0.0);\nvec3 shadowPos = shadowRayPosition;\n" +
            "result += worldShadowVector;\nreturn result;\n}\n" +
            "vec3 glassTint = vec3(1.0);\n" +
            "if (materialMask.particle > 0.5){\n\t\tParticleLighting(ViewPos_From_ScreenPos());\n}"
        assertTrue(IterationRpFluidCompat.matchesFog(source))
        assertFalse(IterationRpFluidCompat.matchesFog(null))
        for (marker in listOf("UnderwaterVolumetricFog", "vec3 result", "shadowRayPosition", "return result",
            "worldShadowVector", "glassTint", "ParticleLighting", "ViewPos_From_ScreenPos")) {
            assertFalse(IterationRpFluidCompat.matchesFog(source.replace(marker, "other")))
        }
    }

    @Test
    fun `fallback accepts family versions but rejects unrelated archives`() {
        assertEquals(FluidShaderPack.BSL, FluidShaderPack.identify("BSL_v10.1.8.zip", null))
        assertEquals(FluidShaderPack.COMPLEMENTARY, FluidShaderPack.identify("ComplementaryUnbound_r5.10", null))
        assertEquals(FluidShaderPack.ITERATION_RP, FluidShaderPack.identify("IterationRP-Shaders-v0.8.7.zip", null))
        assertEquals(FluidShaderPack.DERIVATIVE, FluidShaderPack.identify("Derivative-Shaders-All-Versions.zip", null))
        assertEquals(FluidShaderPack.NONE, FluidShaderPack.identify(null, null))
        assertEquals(FluidShaderPack.NONE, FluidShaderPack.identify("OtherBSL_v10.1.8.zip", emptyMap()))
        assertEquals(FluidShaderPack.NONE, FluidShaderPack.identify("Other", mapOf("option.ABOUT" to "Custom")))
    }
}
