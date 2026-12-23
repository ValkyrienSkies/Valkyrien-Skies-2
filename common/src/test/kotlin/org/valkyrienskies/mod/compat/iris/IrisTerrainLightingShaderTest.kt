package org.valkyrienskies.mod.compat.iris

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.compat.iris.IrisLightCoords.LightCarrier
import org.valkyrienskies.mod.compat.iris.IrisLightCoords.Response
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Carrier
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Mode
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Program

class IrisTerrainLightingShaderTest {
    private val all = Mode(true, true, true, false)
    private val aoOnly = Mode(true, false, true, false)
    private val perVertex = Mode(false, false, true, false)

    // What a driver would read back from a vertex shader that passes the light on as level / 15, in the first of its outputs' components.
    private val light = IrisLightCoords.Runner { _, _, components, vertices ->
        FloatArray(components * vertices) { i ->
            when (i % components) { 0 -> (i / components % 16) / 15f; 1 -> (i / components / 16) / 15f; else -> 0.5f }
        }
    }
    private val lightLess = IrisLightCoords.Runner { _, _, components, vertices -> FloatArray(components * vertices) }
    private val perLevel = Response(1 / 15f, 0f, 0f, 1f)
    private fun lightIn(carrier: Carrier) =
        listOf(LightCarrier(carrier, arrayOf(perLevel, null), arrayOf(null, perLevel)))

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
        val patched = IrisTerrainLightingShader.vertex(plainVertex, all, "")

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
        // The light's vertex half; what it lights is up to the fragment stage.
        assertTrue(patched.contains("vsf_emitShade(vsFromOrigin, u_VsRenderOrigin, vsWorldNormal, vsShip ? 15.0 : vsGiven.y,"))
        assertTrue(patched.contains("flat out uvec4 v_VsShadeShips;"))
        assertFalse(patched.contains("vs_irisLightAt("))
        // The AO vertex half, fed Iris's normal (which this pack never declared), with its varyings.
        assertTrue(patched.contains("out vec4 v_VsAoManhattan[VSAO_SLOTS];"))
        assertTrue(patched.contains("vsao_emit(vsTakesAo, vsWorldPos, vsWorldNormal, u_VsSelfShipIndex);"))
        assertTrue(patched.contains("flat out vec4 vs_irisTerrainNormal;"))
        assertEquals(1, Regex("""\bin vec3 iris_Normal;""").findAll(patched).count())
        assertTrue(IrisTerrainLightingShader.isPatchedVertex(patched))
        assertTrue(IrisTerrainLightingShader.isPerFragmentVertex(patched))
        assertEquals(patched, IrisTerrainLightingShader.vertex(patched, all, ""))
    }

    @Test
    fun `per vertex the AO goes into the vertex colour, the light into the light coordinate, and nothing crosses over`() {
        val patched = IrisTerrainLightingShader.vertex(plainVertex, perVertex, "")
        assertFalse(IrisTerrainLightingShader.isPerFragmentVertex(patched))
        assertTrue(patched.contains("vs_irisShipAo(vsWorldPos, vsWorldNormal, u_VsSelfShipIndex)"))
        assertTrue(patched.contains("_vert_color.rgb * vsAo"))
        assertTrue(patched.contains("vec2 vsLight = vs_irisLightAt(vsGiven, vsFromOrigin, vsWorldNormal,"))
        assertTrue(patched.contains("#define VS_SHADE_NO_VARYINGS"))
        // The ship AO include's varyings are switched off, and nothing else declares any.
        assertTrue(patched.contains("#define VS_AO_NO_VARYINGS"))
        val outsideInclude = Regex("""(?s)#ifdef VS_SHADE_NO_VARYINGS.*?#endif""").replace(
            Regex("""(?s)#ifndef VS_AO_NO_VARYINGS.*?#endif""").replace(patched, ""), "")
        assertFalse(Regex("""\bout\s+\w+\s+(?:vs_|v_Vs)""").containsMatchIn(outsideInclude))
    }

    @Test
    fun `moves a pack's iris_Normal declaration above its first use`() {
        // Where Iris puts it when the pack reads gl_Normal: among the pack's declarations, below _vert_init.
        val withNormal = plainVertex.replace("out vec2 lmCoord;", "in vec3 iris_Normal;\nout vec2 lmCoord;")
        val patched = IrisTerrainLightingShader.vertex(withNormal, all, "")
        assertEquals(1, Regex("""\bin vec3 iris_Normal;""").findAll(patched).count())
        assertTrue(patched.indexOf("in vec3 iris_Normal;") < patched.indexOf("vsao_emit(vsTakesAo"))
    }

    @Test
    fun `cuts ships by clip distances around whatever main there is`() {
        val cut = IrisTerrainLightingShader.cut(IrisTerrainLightingShader.vertex(plainVertex, all, ""))!!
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
        assertEquals(listOf(Carrier(null, "tint", "vec4")), IrisTerrainLightingShader.colorCarriers(source))
    }

    @Test
    fun `finds carriers in named and anonymous interface blocks`() {
        // Eclipse's terrain shape, and its water shape.
        val named = vertexSource(
            "out DATA {\n vec4 color;\n vec4 lmtexcoord;\n flat int blockID;\n} data_out;",
            "data_out.color = _vert_color;\ndata_out.lmtexcoord = vec4(0.0);"
        )
        assertEquals(listOf(Carrier("DATA", "color", "vec4")), IrisTerrainLightingShader.colorCarriers(named))
        val anonymous = vertexSource("out DATA {\n vec4 lmtexcoord;\n vec4 color;\n};", "color = vec4(_vert_color.rgb, 1.0);")
        assertEquals(listOf(Carrier("DATA", "color", "vec4")), IrisTerrainLightingShader.colorCarriers(anonymous))
    }

    @Test
    fun `fragment applies per-fragment ship AO to every read of the colour carrier`() {
        val color = listOf(Carrier(null, "color", "vec4"))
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

        val patched = IrisTerrainLightingShader.fragment(fragment, aoOnly, color, listOf())

        assertTrue(patched.contains("void vs_irisTerrainOriginalMain() {"))
        assertTrue(patched.contains("vec4 albedo = vs_irisCopy0 * 2.0;"))
        // A member that happens to share the name is someone else's.
        assertTrue(patched.contains("fog.color.rgb"))
        assertTrue(patched.contains("vs_irisCopy0 = color;"))
        assertTrue(patched.contains("vs_irisCopy0.rgb = vs_irisColor(vs_irisCopy0.rgb, vsAo, vsPaint);"))
        assertTrue(patched.contains("in vec4 v_VsAoManhattan[VSAO_SLOTS];"))
        assertTrue(patched.contains("flat in vec4 vs_irisTerrainNormal;"))
        // The pack's output format is never touched.
        assertFalse(patched.contains("albedoOut.rgb *="))
        assertEquals(patched, IrisTerrainLightingShader.fragment(patched, aoOnly, color, listOf()))
    }

    @Test
    fun `fragment refuses when it reads none of the carriers`() {
        val blank = "#version 410 core\nin vec4 color;\nout vec4 o;\nvoid main() { o = vec4(1.0); }"
        val color = Carrier(null, "color", "vec4")
        assertThrows(IllegalStateException::class.java) {
            IrisTerrainLightingShader.fragment(blank, aoOnly, listOf(color), listOf())
        }
        assertThrows(IllegalStateException::class.java) {
            IrisTerrainLightingShader.fragment(blank, Mode(false, true, true, false), listOf(), lightIn(Carrier(null, "lmCoord", "vec2")))
        }
    }

    @Test
    fun `fragment puts its own light in wherever the light coordinate is read`() {
        // BSL's shape: one of two names in a declaration.
        val fragment = """
            #version 410 core
            in vec2 texCoord, lmCoord;
            in vec4 color;
            out vec4 o;
            float sky(vec2 at) { return at.y * lmCoord.y; }
            void main() { o = color * texture(tex, texCoord) * lmCoord.x * sky(lmCoord); }
        """.trimIndent()
        val patched = IrisTerrainLightingShader.fragment(fragment, all, listOf(Carrier(null, "color", "vec4")),
            lightIn(Carrier(null, "lmCoord", "vec2")))

        assertTrue(patched.contains("in vec2 texCoord, lmCoord;"))
        assertTrue(patched.contains("return at.y * vs_irisCopy1.y;"))
        assertTrue(patched.contains("texture(tex, texCoord) * vs_irisCopy1.x * sky(vs_irisCopy1)"))
        assertTrue(patched.contains("vs_irisCopy1 = lmCoord;"))
        assertTrue(patched.contains("vs_irisCopy1.x += vs_irisLightStep(vec4(0.06666667, 0.0, 0.0, 1.0), vsGiven.x, vsLight.x);"))
        assertTrue(patched.contains("vs_irisCopy1.y += vs_irisLightStep(vec4(0.06666667, 0.0, 0.0, 1.0), vsGiven.y, vsLight.y);"))
        // The VS chunk shaders' own light, not a likeness.
        assertTrue(patched.contains("vec2 vs_terrainLight(") && patched.contains("vec2 vs_shipLight("))
        assertTrue(patched.contains("flat in uvec4 v_VsShadeShips;"))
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

        val plan = IrisTerrainLightingShader.plan(Program(vertex, tcs, tes, gsh, fragment), true, false, lightLess)
        val patched = plan.patch { null }.program()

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
        assertTrue(patched.fragment().contains("vs_irisCopy0 = data_in.color;"))
    }

    @Test
    fun `follows the light coordinate through the stages between`() {
        val block = "DATA {\n vec4 color;\n vec4 lmtexcoord;\n}"
        val vertex = vertexSource("out $block data_out;",
            "data_out.color = _vert_color;\ndata_out.lmtexcoord = vec4(_vert_tex_light_coord / 240.0, 0.0, 0.0);")
        val gsh = "#version 410 core\nlayout(triangles) in;\nlayout(triangle_strip, max_vertices = 3) out;\nin $block data_in[];\n" +
            "out OUT {\n vec4 tint;\n vec4 light;\n} data_out;\nvoid main() { for (int i = 0; i < 3; i++) { " +
            "data_out.light = data_in[i].lmtexcoord; data_out.tint = data_in[i].color; EmitVertex(); } }"
        val fragment = "#version 410 core\nin OUT {\n vec4 tint;\n vec4 light;\n} data_in;\nout vec4 o;\n" +
            "void main() { o = data_in.tint * data_in.light.x; }"
        val lit = IrisLightCoords.Runner { _, outputs, components, vertices ->
            val at = 4 * outputs.indexOf("DATA.lmtexcoord")
            FloatArray(components * vertices) { i ->
                when (i % components - at) { 0 -> (i / components % 16) / 15f; 1 -> (i / components / 16) / 15f; else -> 0.5f }
            }
        }
        val patched = IrisTerrainLightingShader.plan(Program(vertex, null, null, gsh, fragment), true, false, lit).patch { null }
        assertEquals(null, patched.note())
        assertTrue(patched.program().geometry().contains("v_VsShadeShips = v_VsShadeShips_vs0[i];"))
        // Once for every vertex, with the colour, and not again with the light.
        assertEquals(1, Regex("""v_VsShadeShips = """).findAll(patched.program().geometry()).count())
        assertTrue(patched.program().fragment().contains("= data_in.light;"))
        assertTrue(patched.program().fragment().contains(".x += vs_irisLightStep("))
    }

    @Test
    fun `finds the light coordinate by what comes out`() {
        val source = vertexSource("out vec4 tint;\nout vec2 a, b;\nflat out vec2 still;\nout float dark;\nout vec4 unwritten;",
            "a = f(_vert_tex_light_coord);\nb.xy = vec2(1.0);\ntint = _vert_color;\nstill = a;\ndark = 1.0;")
        val seen = mutableListOf<String>()
        val found = IrisLightCoords.find(source) { probe, outputs, components, vertices ->
            assertTrue(probe.contains("_vert_tex_light_coord = ivec2(gl_VertexID % 16, gl_VertexID / 16) * 16;"))
            seen += outputs
            assertEquals(9, components)
            FloatArray(components * vertices) { i ->
                val block = i / components % 16
                val sky = i / components / 16
                when (i % components) {
                    // Some colour lit at the vertex: not the one plus the other.
                    0 -> block * sky / 225f
                    // Held to an end, as BSL does, and upside down.
                    4 -> minOf(block / 15f, 0.9333f)
                    5 -> 1f - sky / 15f
                    else -> 0.25f
                }
            }
        }
        // Flat ones do not count, and the driver has no word of those nothing is written to.
        assertEquals(listOf("tint", "a", "b", "dark"), seen)
        assertEquals(null, found.problem())
        val a = found.carriers().single()
        assertEquals(Carrier(null, "a", "vec2"), a.carrier())
        assertEquals(1 / 15f, a.block()[0].slope(), 1e-6f)
        assertEquals(0.9333f, a.block()[0].high())
        assertEquals(null, a.block()[1])
        assertEquals(-1 / 15f, a.sky()[1].slope(), 1e-6f)
        assertEquals(null, a.sky()[0])
    }

    @Test
    fun `lights at the vertex and says why when no light coordinate is found`() {
        val fragment = "#version 410 core\nin vec4 color;\nout vec4 o;\nvoid main() { o = color; }"
        val curve = IrisLightCoords.Runner { _, _, components, vertices ->
            FloatArray(components * vertices) { i ->
                if (i % components > 0) 0f else (i / components % 16) * (i / components % 16) / 225f
            }
        }
        for ((runner, why) in listOf(lightLess to "to no output", curve to "by a curve",
            IrisLightCoords.Runner { _, _, _, _ -> throw IllegalStateException("error C1234") } to "error C1234")) {
            val patched = IrisTerrainLightingShader.plan(Program(plainVertex, null, null, null, fragment), true, false, runner)
                .patch { null }
            assertTrue(patched.note().contains(why), patched.note())
            assertTrue(patched.program().vertex().contains("_vert_tex_light_coord = vsPaint.a > 0.0 ? ivec2(240) : ivec2(vsLight * 16.0 + 0.5);"))
            assertTrue(IrisTerrainLightingShader.isPerFragmentVertex(patched.program().vertex()))
        }
    }

    @Test
    fun `refuses a stage that does not relay the colour`() {
        val vertex = vertexSource("out vec4 color;", "color = _vert_color;")
        val gsh = "#version 410 core\nlayout(triangles) in;\nlayout(triangle_strip, max_vertices = 3) out;\n" +
            "in vec4 color[];\nout vec4 tint;\nvoid main() { tint = vec4(1.0); EmitVertex(); }"
        val fragment = "#version 410 core\nin vec4 tint;\nout vec4 o;\nvoid main() { o = tint; }"
        assertThrows(IllegalStateException::class.java) {
            IrisTerrainLightingShader.plan(Program(vertex, null, null, gsh, fragment), true, false, lightLess).patch { null }
        }
    }

    @Test
    fun `defers file-scope initialisers that read the colour until the AO is in`() {
        // Amethyst's shape: the input copied into a global at file scope, which runs before main.
        val fragment = """
            #version 410 core
            in vec4 color;
            vec4 glColor = color;
            vec3 tint = glColor.rgb * 0.5;
            const float k = 2.0;
            out vec4 o;
            void main() { o = vec4(tint * k, glColor.a); }
        """.trimIndent()

        val patched = IrisTerrainLightingShader.fragment(fragment, aoOnly, listOf(Carrier(null, "color", "vec4")), listOf())

        assertTrue(patched.contains("vec4 glColor;"))
        assertTrue(patched.contains("vec3 tint;"))
        assertTrue(patched.contains("const float k = 2.0;"))
        val main = patched.substringAfterLast("void main()")
        assertTrue(main.indexOf("vs_irisCopy0.rgb = vs_irisColor(") < main.indexOf("glColor = vs_irisCopy0;"))
        assertTrue(main.indexOf("glColor = vs_irisCopy0;") < main.indexOf("tint = glColor.rgb * 0.5;"))
        assertTrue(main.indexOf("tint = glColor.rgb * 0.5;") < main.indexOf("vs_irisTerrainOriginalMain();"))
    }

    @Test
    fun `a program short of varyings gives up the AO's first, then all, and says so`() {
        val fragment = "#version 410 core\nin vec2 lmCoord;\nin vec4 color;\nout vec4 o;\nvoid main() { o = color * lmCoord.x; }"
        val plan = IrisTerrainLightingShader.plan(Program(plainVertex, null, null, null, fragment), true, false, light)

        // The first one asked about is the one with everything, cuts and all.
        val asked = mutableListOf<Program>()
        val fits = plan.patch { asked += it; null }
        assertTrue(asked.single() === plan.best())
        assertTrue(fits.program().vertex().contains("gl_ClipDistance"))
        assertTrue(IrisTerrainLightingShader.isPerFragmentVertex(fits.program().vertex()))
        assertEquals(null, fits.note())

        val tight = plan.patch { if (it.vertex().contains("vs_irisAoPerFragment")) "error C5041" else null }
        assertTrue(tight.program().vertex().contains("flat out uvec4 v_VsShadeShips;"))
        assertFalse(IrisTerrainLightingShader.isPerFragmentVertex(tight.program().vertex()))
        assertTrue(tight.program().fragment().contains("vs_irisLightStep("))
        assertFalse(tight.program().fragment().contains("vsao_shipAo"))
        assertTrue(tight.note().contains("error C5041"))

        val tighter = plan.patch { if (it.vertex().contains("out vec4 vs_irisTerrainFromOrigin;")) "error C5041" else null }
        assertTrue(IrisTerrainLightingShader.isPatchedVertex(tighter.program().vertex()))
        assertEquals(fragment, tighter.program().fragment())
        assertTrue(tighter.note().contains("all of it is per vertex"))

        // A driver that only refuses the clip distances leaves everything else as it was.
        val uncut = plan.patch { if (it.vertex().contains("gl_ClipDistance")) "error C5041" else null }
        assertFalse(uncut.program().vertex().contains("gl_ClipDistance"))
        assertTrue(IrisTerrainLightingShader.isPerFragmentVertex(uncut.program().vertex()))
        assertTrue(uncut.note().contains("drawn whole at both ends"))
    }
}
