package org.valkyrienskies.mod.compat.iris

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IrisWaterShaderTest {
    private val quad = "#version 120\nvarying vec2 uv;\nvoid main() {\n uv = gl_MultiTexCoord0.xy;\n gl_Position = ftransform();\n}\n"
    private val fog = """
        #version 120
        #extension GL_ARB_shader_texture_lod : enable
        /* RENDERTARGETS: 0,3 */
        uniform int isEyeInWater; // isEyeInWater in a comment
        uniform vec3 fogColor;
        float wetness = float(isEyeInWater);
        vec3 fogged(vec3 c) { return isEyeInWater == 1 ? mix(c, fogColor, 0.5) : c; }
        void main() {
            gl_FragData[0] = vec4(fogged(vec3(1.0)), my.isEyeInWater + isEyeInWater2);
            gl_FragData[1] = vec4(0.0);
        }
    """.trimIndent()

    @Test
    fun `picks fog programs by what they read, not by pack`() {
        assertTrue(IrisWaterShader.isFullScreen("composite7", quad, null, fog))
        assertTrue(IrisWaterShader.isFullScreen("deferred", quad, null, fog))
        assertFalse(IrisWaterShader.isFullScreen("gbuffers_water", quad, null, fog))
        assertFalse(IrisWaterShader.isFullScreen("composite", quad, "geometry", fog))
        assertFalse(IrisWaterShader.isFullScreen("composite", quad, null, fog.replace("isEyeInWater", "eye")))
        // Declared but never read: nothing to hand a value to.
        assertFalse(IrisWaterShader.isFullScreen("composite", quad, null,
            "uniform int isEyeInWater;\nvoid main() { gl_FragData[0] = vec4(0.0); }"))
        assertFalse(IrisWaterShader.isFullScreen("composite", null, null, null))
    }

    @Test
    fun `hands the pack's functions our value and leaves everything else alone`() {
        val patched = IrisWaterShader.fullScreenFragment(fog)
        assertTrue(patched.contains("return vs_eyeInWater == 1 ? mix(c, vs_fogColor, 0.5) : c;"))
        assertTrue(patched.contains("uniform int isEyeInWater; // isEyeInWater in a comment"))
        assertTrue(patched.contains("float wetness = float(isEyeInWater);"))
        assertTrue(patched.contains("my.isEyeInWater + isEyeInWater2"))
        // Iris takes the pack's targets out of this comment.
        assertTrue(patched.contains("/* RENDERTARGETS: 0,3 */"))
        assertTrue(patched.indexOf("int vs_eyeInWater;") > patched.indexOf("#extension"))
        assertTrue(patched.indexOf("int vs_eyeInWater;") < patched.indexOf("vec3 fogged("))
        assertTrue(patched.contains("gl_FragData[0] = mix(vs_dry0, gl_FragData[0], vs_wetShare);"))
        assertTrue(patched.contains("gl_FragData[1] = mix(vs_dry1, gl_FragData[1], vs_wetShare);"))
        assertEquals(patched, IrisWaterShader.fullScreenFragment(patched))
    }

    @Test
    fun `mixes declared outputs but not integer ones`() {
        val outputs = IrisWaterShader.colorOutputs(
            "layout(location = 0) out vec3 a;\nlayout(location = 1) out vec4 b, c;\nout uvec4 d;\nvoid f(out vec3 e) { }\n")
        assertEquals(listOf("vec3 a", "vec4 b", "vec4 c"), outputs.map { it.joinToString(" ") })
    }

    @Test
    fun `takes the quad's own coordinate in either profile`() {
        assertTrue(IrisWaterShader.fullScreenVertex(quad).contains("vs_waterScreen = gl_MultiTexCoord0.xy;"))
        val compat = quad.replace("120", "430 compatibility")
        assertTrue(IrisWaterShader.fullScreenVertex(compat).contains("vs_waterScreen = gl_MultiTexCoord0.xy;"))
        val core = "#version 330 core\nin vec3 vaPosition;\nvoid main() { gl_Position = vec4(vaPosition, 1.0); }"
        val patched = IrisWaterShader.fullScreenVertex(core)
        assertTrue(patched.contains("in vec2 vaUV0;"))
        assertTrue(patched.contains("vs_waterScreen = vaUV0;"))
    }

    @Test
    fun `places our own fluid without the pack's waves`() {
        val water = "#version 120\nattribute vec4 mc_Entity;\nvoid main() {\n if (mc_Entity.x == 8.0) wave();\n gl_Position = ftransform();\n}\n"
        assertTrue(IrisWaterShader.isSurface("gbuffers_water", water, null, fog))
        assertFalse(IrisWaterShader.isSurface("gbuffers_water", quad, null, fog))
        val patched = IrisWaterShader.surfaceVertex(water)
        assertTrue(patched.contains("if (vs_entity.x == 8.0) wave();"))
        assertTrue(patched.contains("attribute vec4 mc_Entity;"))
        assertTrue(patched.indexOf("vs_entity = vec4(-1.0);") < patched.indexOf("vs_entity = mc_Entity;"))
        assertTrue(patched.contains("if (vs_SimFluid) gl_Position = vs_still;"))
    }
}
