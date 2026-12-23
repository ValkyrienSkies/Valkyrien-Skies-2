package org.valkyrienskies.mod.compat.iris

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.ColorCarrier

class IrisTerrainLightingShaderTest {
    // The shape Iris's Sodium transform gives every terrain vertex shader, with the pack's declarations and main
    // swapped in.
    private fun vertexSource(declarations: String, body: String) = """
        #version 410 core
        in ivec2 a_LightCoord;
        in vec4 a_Color;
        in uvec4 a_PosId;
        uniform vec3 u_RegionOffset;
        vec3 _vert_position;
        ivec2 _vert_tex_light_coord;
        vec4 _vert_color;
        uint _draw_id;
        void _vert_init() {
            _vert_position = vec3(a_PosId.xyz);
            _vert_tex_light_coord = a_LightCoord;
            _vert_color = a_Color;
            _draw_id = a_PosId.w;
        }
        vec3 _get_draw_translation(uint pos) { return vec3(0.0); }
        vec4 getVertexPosition() { return vec4(_vert_position + u_RegionOffset, 1.0); }
        $declarations
        void main() {
            _vert_init();
            $body
            gl_Position = vec4(getVertexPosition().xyz, 1.0);
        }
    """.trimIndent()

    // BSL's shape: plain varyings with the pack's own names.
    private val plainVertex = vertexSource(
        "out vec2 lmCoord;\nout vec4 color;",
        "lmCoord = vec2(_vert_tex_light_coord) / 256.0;\ncolor = _vert_color;"
    )

    @Test
    fun `wraps _vert_init and leaves the pack's main alone`() {
        assertTrue(IrisTerrainLightingShader.canPatchVertex(plainVertex))
        val patched = IrisTerrainLightingShader.vertex(plainVertex, true)

        assertTrue(patched.contains("void vs_irisVertInitBase() {"))
        assertEquals(1, Regex("""void _vert_init\(\) \{""").findAll(patched).count())
        // Ours sits right after the original, so it precedes every caller however main has been wrapped; the
        // Iris helpers defined further down are reached through prototypes.
        val ours = patched.indexOf("void _vert_init() {")
        assertTrue(ours > patched.indexOf("void vs_irisVertInitBase() {"))
        assertTrue(ours < patched.indexOf("vec3 _get_draw_translation(uint pos) {"))
        assertTrue(ours < patched.indexOf("void main()"))
        assertTrue(patched.indexOf("vec4 getVertexPosition();") < ours)
        assertTrue(patched.contains("lmCoord = vec2(_vert_tex_light_coord) / 256.0;"))
        assertTrue(patched.contains("_vert_tex_light_coord = vsLight;"))
        // Light stays fractional: a rounded level flickers on its rounding edge.
        assertFalse(patched.contains("floor(vsShipLight"))
        // The AO vertex half, fed Iris's normal (which this pack never declared), with its varyings.
        assertTrue(patched.contains("out vec4 v_VsAoManhattan[VSAO_SLOTS];"))
        assertTrue(patched.contains("vsao_emit(!vsNoAo, vsWorldPos, vsWorldNormal, u_VsSelfShipIndex);"))
        assertTrue(patched.contains("flat out vec3 vs_irisTerrainNormal;"))
        assertEquals(1, Regex("""\bin vec3 iris_Normal;""").findAll(patched).count())
        assertTrue(IrisTerrainLightingShader.isPatchedVertex(patched))
        assertTrue(IrisTerrainLightingShader.isPerFragmentVertex(patched))
        assertEquals(patched, IrisTerrainLightingShader.vertex(patched, true))
    }

    @Test
    fun `per-vertex AO goes into the vertex colour and nothing crosses to the fragment stage`() {
        val patched = IrisTerrainLightingShader.vertex(plainVertex, false)
        assertFalse(IrisTerrainLightingShader.isPerFragmentVertex(patched))
        assertTrue(patched.contains("vs_irisShipAo(vsWorldPos, vsWorldNormal, u_VsSelfShipIndex)"))
        assertTrue(patched.contains("_vert_color.rgb * vsAo"))
        // The ship AO include's varyings are switched off, and nothing else declares any.
        assertTrue(patched.contains("#define VS_AO_NO_VARYINGS"))
        val outsideInclude = Regex("""(?s)#ifndef VS_AO_NO_VARYINGS.*?#endif""").replace(patched, "")
        assertFalse(Regex("""\bout\s+\w+\s+(?:vs_|v_Vs)""").containsMatchIn(outsideInclude))
    }

    @Test
    fun `moves a pack's iris_Normal declaration above its first use`() {
        // Where Iris puts it when the pack reads gl_Normal: among the pack's declarations, below _vert_init.
        val withNormal = plainVertex.replace("out vec2 lmCoord;", "in vec3 iris_Normal;\nout vec2 lmCoord;")
        val patched = IrisTerrainLightingShader.vertex(withNormal, true)
        assertEquals(1, Regex("""\bin vec3 iris_Normal;""").findAll(patched).count())
        assertTrue(patched.indexOf("in vec3 iris_Normal;") < patched.indexOf("vsao_emit(!vsNoAo"))
    }

    @Test
    fun `cuts ships by clip distances around whatever main there is`() {
        val cut = IrisTerrainLightingShader.cut(IrisTerrainLightingShader.vertex(plainVertex, true))!!
        assertTrue(cut.contains("void vs_irisUncutMain() {"))
        assertEquals(1, Regex("""\bvoid main\(\)""").findAll(cut).count())
        // The lighting patch declares the ship's matrix already; the shadow program, which it leaves alone, does not.
        assertEquals(1, Regex("""\buniform mat4 u_VsLocalToWorld;""").findAll(cut).count())
        val shadow = IrisTerrainLightingShader.cut(plainVertex)!!
        assertEquals(1, Regex("""\buniform mat4 u_VsLocalToWorld;""").findAll(shadow).count())
        // Never on top of a pack's own.
        assertEquals(null, IrisTerrainLightingShader.cut(plainVertex + "\nout float gl_ClipDistance[1];"))
    }

    @Test
    fun `refuses vertex sources without Iris's _vert_init`() {
        assertFalse(IrisTerrainLightingShader.canPatchVertex("#version 330 core\nvoid main() {}\n"))
    }

    @Test
    fun `follows the vertex colour through locals and swizzles to plain outputs`() {
        val source = vertexSource(
            "out vec4 tint;\nout vec3 other;\nout vec4 unrelated;",
            "vec4 c = _vert_color;\nc.rgb *= 0.5;\ntint = vec4(c.rgb, 1.0);\nunrelated = vec4(1.0);"
        )
        assertEquals(listOf(ColorCarrier(null, "tint", "vec4")), IrisTerrainLightingShader.colorCarriers(source))
    }

    @Test
    fun `finds carriers in named and anonymous interface blocks`() {
        // Eclipse's terrain shape, and its water shape.
        val named = vertexSource(
            "out DATA {\n vec4 color;\n vec4 lmtexcoord;\n flat int blockID;\n} data_out;",
            "data_out.color = _vert_color;\ndata_out.lmtexcoord = vec4(0.0);"
        )
        assertEquals(listOf(ColorCarrier("DATA", "color", "vec4")), IrisTerrainLightingShader.colorCarriers(named))
        val anonymous = vertexSource("out DATA {\n vec4 lmtexcoord;\n vec4 color;\n};", "color = vec4(_vert_color.rgb, 1.0);")
        assertEquals(listOf(ColorCarrier("DATA", "color", "vec4")), IrisTerrainLightingShader.colorCarriers(anonymous))
    }

    @Test
    fun `fragment applies per-fragment ship AO to every read of the colour carrier`() {
        val vertex = IrisTerrainLightingShader.vertex(plainVertex, true)
        val fragment = """
            #version 410 core
            struct Fog { vec4 color; };
            uniform Fog fog;
            in vec4 color;
            layout(location = 0) out vec4 albedoOut;
            void main() {
                vec4 albedo = color * 2.0;
                albedoOut = vec4(albedo.rgb + fog.color.rgb, color.a);
            }
        """.trimIndent()

        val patched = IrisTerrainLightingShader.fragment(fragment, vertex)

        assertTrue(patched.contains("void vs_irisTerrainOriginalMain() {"))
        assertTrue(patched.contains("vec4 albedo = vs_irisAoColor0 * 2.0;"))
        // A member that happens to share the name is someone else's.
        assertTrue(patched.contains("fog.color.rgb"))
        assertTrue(patched.contains("vs_irisAoColor0 = color;"))
        assertTrue(patched.contains("vs_irisAoColor0.rgb = vs_irisAoColor(vs_irisAoColor0.rgb, vsAo);"))
        // Debug paint arrives the same way, replacing the colour instead.
        assertTrue(patched.contains("in vec4 vs_irisDebugPaint;"))
        assertTrue(patched.contains("in vec4 v_VsAoManhattan[VSAO_SLOTS];"))
        assertTrue(patched.contains("flat in vec3 vs_irisTerrainNormal;"))
        // The pack's output format is never touched.
        assertFalse(patched.contains("albedoOut.rgb *="))
        assertEquals(patched, IrisTerrainLightingShader.fragment(patched, vertex))
    }

    @Test
    fun `fragment refuses when it reads none of the carriers`() {
        val vertex = IrisTerrainLightingShader.vertex(plainVertex, true)
        assertThrows(IllegalStateException::class.java) {
            IrisTerrainLightingShader.fragment("#version 410 core\nout vec4 o;\nvoid main() { o = vec4(1.0); }", vertex)
        }
    }

    @Test
    fun `relays the AO varyings through tessellation and geometry stages beside the colour`() {
        // Eclipse's shape: the colour carried in a named block, copied per invocation, interpolated, re-emitted.
        val vertex = vertexSource(
            "out DATA {\n vec4 color;\n flat int blockID;\n} data_out;",
            "data_out.color = _vert_color;"
        )
        val block = "DATA {\n vec4 color;\n flat int blockID;\n}"
        val tcs = """
            #version 410 core
            layout(vertices = 3) out;
            in $block data_in[];
            out $block data_out[];
            void main() {
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                data_out[gl_InvocationID].color = data_in[gl_InvocationID].color;
            }
        """.trimIndent()
        val tes = """
            #version 410 core
            layout(triangles) in;
            in $block data_in[];
            out $block data_out;
            void main() {
                data_out.color = gl_TessCoord.x * data_in[0].color + gl_TessCoord.y * data_in[1].color + gl_TessCoord.z * data_in[2].color;
            }
        """.trimIndent()
        val gsh = """
            #version 410 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            in $block data_in[];
            out $block data_out;
            void main() {
                for (int i = 0; i < 3; i++) { data_out.color = data_in[i].color; EmitVertex(); }
            }
        """.trimIndent()
        val fragment = """
            #version 410 core
            in $block data_in;
            out vec4 o;
            void main() { o = data_in.color; }
        """.trimIndent()

        val patched = IrisTerrainLightingShader.patchProgram(
            IrisTerrainLightingShader.Program(vertex, tcs, tes, gsh, fragment)
        ).program()

        assertTrue(patched.vertex().contains("out vec4 v_VsAoManhattan_vs0[VSAO_SLOTS];"))
        assertTrue(patched.tessControl().contains(
            "v_VsAoManhattan_vs1[gl_InvocationID][0] = v_VsAoManhattan_vs0[gl_InvocationID][0];"))
        // Smooth varyings take the pack's interpolation; flat ones its first input.
        assertTrue(patched.tessEval().contains(
            "v_VsAoManhattan_vs2[0] = gl_TessCoord.x * v_VsAoManhattan_vs1[0][0] + gl_TessCoord.y * v_VsAoManhattan_vs1[1][0]"))
        assertTrue(patched.tessEval().contains("v_VsAoCells_vs2[0] = v_VsAoCells_vs1[0][0];"))
        assertTrue(patched.tessEval().contains("#extension GL_ARB_arrays_of_arrays : require"))
        // The last stage hands the plain names to the fragment half.
        assertTrue(patched.geometry().contains("v_VsAoManhattan[0] = v_VsAoManhattan_vs2[i][0];"))
        assertTrue(patched.geometry().contains("flat out uvec4 v_VsAoCells[3];"))
        assertTrue(patched.fragment().contains("vs_irisAoColor0 = data_in.color;"))
    }

    @Test
    fun `refuses a stage that does not relay the colour`() {
        val vertex = vertexSource("out vec4 color;", "color = _vert_color;")
        val gsh = "#version 410 core\nlayout(triangles) in;\nlayout(triangle_strip, max_vertices = 3) out;\n" +
            "in vec4 color[];\nout vec4 tint;\nvoid main() { tint = vec4(1.0); EmitVertex(); }"
        val fragment = "#version 410 core\nin vec4 tint;\nout vec4 o;\nvoid main() { o = tint; }"
        assertThrows(IllegalStateException::class.java) {
            IrisTerrainLightingShader.patchProgram(IrisTerrainLightingShader.Program(vertex, null, null, gsh, fragment))
        }
    }

    @Test
    fun `defers file-scope initialisers that read the colour until the AO is in`() {
        // Amethyst's shape: the input copied into a global at file scope, which runs before main.
        val vertex = IrisTerrainLightingShader.vertex(plainVertex, true)
        val fragment = """
            #version 410 core
            in vec4 color;
            vec4 glColor = color;
            vec3 tint = glColor.rgb * 0.5;
            const float k = 2.0;
            out vec4 o;
            void main() { o = vec4(tint * k, glColor.a); }
        """.trimIndent()

        val patched = IrisTerrainLightingShader.fragment(fragment, vertex)

        assertTrue(patched.contains("vec4 glColor;"))
        assertTrue(patched.contains("vec3 tint;"))
        assertTrue(patched.contains("const float k = 2.0;"))
        val main = patched.substringAfterLast("void main()")
        assertTrue(main.indexOf("vs_irisAoColor0.rgb = vs_irisAoColor(") < main.indexOf("glColor = vs_irisAoColor0;"))
        assertTrue(main.indexOf("glColor = vs_irisAoColor0;") < main.indexOf("tint = glColor.rgb * 0.5;"))
        assertTrue(main.indexOf("tint = glColor.rgb * 0.5;") < main.indexOf("vs_irisTerrainOriginalMain();"))
    }

    @Test
    fun `a program that cannot hold the AO varyings gets per-vertex AO and says so`() {
        val fragment = "#version 410 core\nin vec4 color;\nout vec4 o;\nvoid main() { o = color; }"
        val program = IrisTerrainLightingShader.Program(plainVertex, null, null, null, fragment)

        val fits = IrisTerrainLightingShader.patchProgram(program, false) { null }
        assertTrue(IrisTerrainLightingShader.isPerFragmentVertex(fits.program().vertex()))
        assertEquals(null, fits.note())

        val tight = IrisTerrainLightingShader.patchProgram(program, false) { "error C5041" }
        assertTrue(IrisTerrainLightingShader.isPatchedVertex(tight.program().vertex()))
        assertFalse(IrisTerrainLightingShader.isPerFragmentVertex(tight.program().vertex()))
        assertEquals(fragment, tight.program().fragment())
        assertTrue(tight.note().contains("error C5041"))
    }
}
