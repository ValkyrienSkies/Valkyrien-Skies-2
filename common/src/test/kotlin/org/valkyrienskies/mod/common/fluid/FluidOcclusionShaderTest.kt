package org.valkyrienskies.mod.common.fluid

import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import org.joml.Matrix4d
import org.joml.Matrix4f
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.lwjgl.BufferUtils
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL12.*
import org.lwjgl.opengl.GL13.*
import org.lwjgl.opengl.GL15.*
import org.lwjgl.opengl.GL21.*
import org.lwjgl.opengl.GL20.*
import org.lwjgl.opengl.GL30.*
import org.lwjgl.opengl.GL33.*
import org.lwjgl.opengl.GL31.GL_TEXTURE_BUFFER
import org.lwjgl.opengl.GL31.GL_TEXTURE_BINDING_BUFFER
import org.valkyrienskies.core.api.ships.ClientShip
import org.valkyrienskies.core.internal.physics.VsiFluidFloodedVoxel
import org.valkyrienskies.core.internal.physics.VsiFluidGameplaySnapshot
import org.valkyrienskies.core.internal.physics.VsiFluidTopologyVoxel
import org.valkyrienskies.core.internal.world.VsiClientShipWorld
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.compat.flooding.shaders.ShaderFluidFog
import org.valkyrienskies.mod.compat.flooding.shaders.bliss.BlissFluidCompat
import org.valkyrienskies.mod.compat.flooding.shaders.derivative.DerivativeFluidCompat
import org.valkyrienskies.mod.compat.sodium.SodiumCompat
import net.minecraft.SharedConstants
import net.minecraft.server.Bootstrap
import net.minecraft.client.multiplayer.ClientChunkCache
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.resources.ResourceLocation
import org.joml.Vector3d
import org.joml.primitives.AABBd
import java.io.File
import java.util.function.Function
import java.util.zip.ZipFile
import kotlin.math.exp

/** Run with -PfluidGlTests=true on a machine with an OpenGL 3.3 driver. No visible window. */
@EnabledIfSystemProperty(named = "vs.test.fluidGL", matches = "true")
class FluidOcclusionShaderTest {
    @Test
    fun `ship shadow resources and fluid samplers work on the Minecraft OpenGL 3_2 context`() {
        assertTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 2)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(16, 16, "Ship shading compatibility", 0, 0)
        assertNotEquals(0L, window)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            println("Shadow compatibility context: ${glGetString(GL_VERSION)}")
            verifyShadingSamplerIsolation()
        } finally {
            GL.setCapabilities(null)
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    @Test
    fun `production shader compiles and uploaded masks preserve dry air on the GPU`() {
        SharedConstants.tryDetectVersion()
        Bootstrap.bootStrap()
        assertTrue(glfwInit(), "GLFW initialization failed")
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(16, 16, "Fluid mask test", 0, 0)
        assertNotEquals(0L, window, "Could not create hidden GL context")
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            println("Fluid shader GPU: ${glGetString(GL_RENDERER)}, ${glGetString(GL_VERSION)}")
            val vertexSource = resource("core/rendertype_translucent.vsh")
            val fragmentSource = expandImports(resource("core/rendertype_translucent.fsh"))
            val production = program(expandImports(vertexSource), expandImports(fragmentSource))
            // Terrain uses the same atlas allocation as Sodium and exterior fog.
            for (slot in 0..8) {
                assertEquals(-1, glGetUniformLocation(production, "VsFluidOcclusionMask$slot"))
            }
            verifyShadingSamplerIsolation()
            verifyRendererUploadAndCleanup(production)
            glDeleteProgram(production)
            verifyOverflowRendering(fragmentSource)
            verifyOverflowRendering(resource("core/rendertype_solid.fsh"))
            verifyOverflowRendering(fragmentSource, "sodium")
            verifyOverflowRendering(fragmentSource, "iris")
            verifyInstalledTerrainShaders()
            verifyTerrainTextureState()
            verifyIrisSamplerReservation()
            verifyShaderPackReload()
            val retained = program(expandImports(resource("core/vs_retained_fluid.vsh")), expandImports(resource("core/vs_retained_fluid.fsh")))
            glDeleteProgram(retained)
            verifyMaterialInterfaces()
            verifyWaterFieldRecenter()
            verifyExteriorFog()

            // Execute the exact production decoder functions with controlled fragment positions.
            val constants = fragmentSource.substring(
                fragmentSource.indexOf("const int VS_FLUID_MASK_WIDTH_SHIFT"),
                fragmentSource.indexOf("bool vs_fluidUvWithin"),
            )
            val decoder = fragmentSource.substring(
                fragmentSource.indexOf("uint vs_fetchFluidMaskWord"), fragmentSource.indexOf("void main()"),
            )
            val harness = program("""
                #version 150
                void main() {
                    vec2 p = gl_VertexID == 0 ? vec2(-1.0, -1.0) :
                        (gl_VertexID == 1 ? vec2(3.0, -1.0) : vec2(-1.0, 3.0));
                    gl_Position = vec4(p, 0.0, 1.0);
                }
            """.trimIndent(), """
                #version 150
                uniform sampler2D Mask;
                uniform vec3 TestPoint;
                uniform vec3 Grid;
                uniform vec3 CameraLocal;
                uniform mat4 WorldToShip;
                uniform int PartialCount;
                out vec4 Color;
                #define valkyrienair_CamRelPos TestPoint
                $constants
                $decoder
                void main() {
                    bool dry = vs_shouldCullFluid(Mask, Grid, CameraLocal, WorldToShip, PartialCount);
                    Color = dry ? vec4(1.0, 0.0, 0.0, 1.0) : vec4(0.0, 0.0, 0.0, 1.0);
                }
            """.trimIndent())
            val texture = glGenTextures()
            val vao = glGenVertexArrays()
            try {
                glUseProgram(harness)
                glBindVertexArray(vao)
                glBindTexture(GL_TEXTURE_2D, texture)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
                glUniform1i(glGetUniformLocation(harness, "Mask"), 0)
                glUniform1i(glGetUniformLocation(harness, "VsFluidOverflowMasks"), FluidOcclusionOverflow.MASK_UNIT)
                glUniform1i(glGetUniformLocation(harness, "VsFluidOverflowDescriptors"), FluidOcclusionOverflow.DESCRIPTOR_UNIT)
                glUniform1i(glGetUniformLocation(harness, "VsFluidOverflowCount"), 0)
                glUniform3f(glGetUniformLocation(harness, "CameraLocal"), 0f, 0f, 0f)
                setMatrix(harness, Matrix4f())
                glViewport(0, 0, 1, 1)

                val topology = maskTopology(*(0..256).map { Triple(it, 0, 0) }.toTypedArray())
                val flooding = maskFlooding(*(1..255).map {
                    VsiFluidFloodedVoxel(it, 0, 0, 17, it, 0)
                }.toTypedArray())
                val mixed = FluidOcclusionMaskData.build(topology, flooding)!!
                upload(harness, mixed)
                assertPixel(harness, 0.5f, 0.5f, 0.5f, true)
                assertPixel(harness, 255.5f, 0.999f, 0.5f, false)
                for (fill in 1..254) {
                    val height = fill / 255f
                    assertPixel(harness, fill + 0.5f, height - 0.001f, 0.5f, false)
                    assertPixel(harness, fill + 0.5f, height + 0.001f, 0.5f, true)
                }
                assertPixel(harness, -0.1f, 0.5f, 0.5f, false)
                assertPixel(harness, 257f, 0.5f, 0.5f, false)

                // Reuse the same texture/program for a dry-only update, then restore mixed data.
                val binary = FluidOcclusionMaskData.build(topology, null)!!
                upload(harness, binary)
                assertPixel(harness, 255.5f, 0.5f, 0.5f, true)
                upload(harness, mixed)
                assertPixel(harness, 255.5f, 0.5f, 0.5f, false)

                // Rotation maps world X to local Y. The height test must operate in local space.
                setMatrix(harness, Matrix4f().rotationZ((Math.PI / 2).toFloat()))
                assertPixel(harness, 0.25f, -128.5f, 0.5f, false)
                assertPixel(harness, 0.75f, -128.5f, 0.5f, true)
                setMatrix(harness, Matrix4f())

                val upperVoid = (8L shl 5) or (16L shl 15) or (16L shl 20) or (16L shl 25)
                val fineTopology = FluidTopologyClientCache.CachedSnapshot(
                    maskTopology(Triple(0, 0, 0)).snapshot.copy(voxels = listOf(
                        VsiFluidTopologyVoxel(0, 0, 0, 1, listOf(upperVoid or (1L shl 30))))))
                val fineWater = maskFlooding(VsiFluidFloodedVoxel(0, 0, 0, 17, 128, 0,
                    listOf(org.valkyrienskies.core.internal.physics.VsiFluidFloodedRegion(upperVoid.toInt(), 17, 0.75))))
                val fineMask = FluidOcclusionMaskData.build(fineTopology, fineWater)!!
                assertTrue(fineMask.partialCount < 0)
                upload(harness, fineMask)
                assertPixel(harness, 0.5f, 0.25f, 0.5f, false)
                assertPixel(harness, 0.5f, 0.65f, 0.5f, false)
                assertPixel(harness, 0.5f, 0.9f, 0.5f, true)
                setMatrix(harness, Matrix4f().rotationZ((Math.PI / 2).toFloat()))
                assertPixel(harness, 0.9f, -0.5f, 0.5f, true)
                assertPixel(harness, 0.65f, -0.5f, 0.5f, false)
                setMatrix(harness, Matrix4f())

                val n = 1.0 / kotlin.math.sqrt(2.0)
                val bounds = (16 shl 15) or (16 shl 20) or (16 shl 25)
                val tilted = VsiFluidFloodedVoxel(0, 0, 0, 17, 128, 0, emptyList(), listOf(
                    org.valkyrienskies.core.internal.physics.VsiFluidSurfaceRegion(bounds, n, n, 0.0, 0.0, n,
                        listOf(org.valkyrienskies.core.internal.physics.VsiFluidSurfaceConstituent(17, 127.5)))))
                upload(harness, FluidOcclusionMaskData.build(maskTopology(Triple(0, 0, 0)), maskFlooding(tilted))!!)
                assertPixel(harness, 0.1f, 0.75f, 0.5f, false)
                assertPixel(harness, 0.9f, 0.25f, 0.5f, true)
                assertPixel(harness, 0.25f, 0.25f, 0.5f, false)
                assertPixel(harness, 0.75f, 0.75f, 0.5f, true)

                upload(harness, FluidOcclusionMaskDataTest.largeSparseMask())
                assertPixel(harness, 0.5f, 0.5f, 128.5f, true)
                assertPixel(harness, 255.5f, 255.5f, 255.5f, false)
                assertPixel(harness, 255.5f, 255.999f, 255.5f, true)
                assertPixel(harness, 254.5f, 255.5f, 255.5f, false)
                assertEquals(GL_NO_ERROR, glGetError())
            } finally {
                glDeleteTextures(texture)
                glDeleteVertexArrays(vao)
                glDeleteProgram(harness)
            }
        } finally {
            GL.setCapabilities(null)
            glfwMakeContextCurrent(0)
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun upload(program: Int, data: FluidOcclusionMaskData) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, FluidOcclusionMaskData.TEXTURE_WIDTH,
            data.textureHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, data.bytes)
        glUniform3f(glGetUniformLocation(program, "Grid"), data.sizeX.toFloat(), data.sizeY.toFloat(), data.sizeZ.toFloat())
        glUniform1i(glGetUniformLocation(program, "PartialCount"), data.partialCount)
    }

    private fun verifyRendererUploadAndCleanup(program: Int) {
        if (!RenderSystem.isOnRenderThread()) RenderSystem.initRenderThread()
        val type = FluidOcclusionRenderer::class.java
        val masksField = type.getDeclaredField("SHIP_MASKS").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val masks = masksField.get(null) as Long2ObjectOpenHashMap<Any>
        val maskType = Class.forName("org.valkyrienskies.mod.common.fluid.FluidOcclusionRenderer\$ShipMask")
        val mask = maskType.getDeclaredConstructor(Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.newInstance(7L)
        val update = maskType.declaredMethods.first { it.name == "update" }.apply { isAccessible = true }
        val textureField = maskType.getDeclaredField("textureId").apply { isAccessible = true }
        val handles = type.getDeclaredMethod("handles", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(null, program)
        val upload = type.declaredMethods.first { it.name == "uploadShipSlot" }.apply { isAccessible = true }
        val ship = mockk<ClientShip>(relaxed = true)
        every { ship.renderTransform.worldToShip } returns Matrix4d()
        val topology = maskTopology(Triple(0, 0, 0), Triple(1, 0, 0))
        val partial = maskFlooding(VsiFluidFloodedVoxel(1, 0, 0, 17, 128, 0))
        masks.put(7L, mask)
        glUseProgram(program)
        try {
            assertEquals(true, update.invoke(mask, topology, partial))
            upload.invoke(null, handles, 3, ship, mask, 0.0, 0.0, 0.0)
            assertEquals(textureField.getInt(mask), glGetInteger(GL_TEXTURE_BINDING_2D))
            val bytes = BufferUtils.createByteBuffer(FluidOcclusionMaskData.TEXTURE_WIDTH * 4)
            glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, bytes)
            val expected = FluidOcclusionMaskData.build(topology, partial)!!.bytes
            for (index in 0 until expected.capacity()) assertEquals(expected.get(index), bytes.get(index))

            // A sentinel GPU edit detects a redundant upload without mocking the GL driver.
            bytes.put(0, (bytes.get(0).toInt() xor 127).toByte())
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, FluidOcclusionMaskData.TEXTURE_WIDTH, 1,
                GL_RGBA, GL_UNSIGNED_BYTE, bytes)
            val pressureOnly = FloodedFluidClientCache.CachedSnapshot(
                floodingSnapshot(VsiFluidFloodedVoxel(1, 0, 0, 19, 128, 100)).copy(streamSequence = 5))
            assertEquals(true, update.invoke(mask, topology, pressureOnly))
            val readback = BufferUtils.createByteBuffer(bytes.capacity())
            glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, readback)
            assertEquals(bytes, readback, "equal mask content must not upload again")

            // A lost texture must still recreate and upload the unchanged CPU mask.
            glDeleteTextures(textureField.getInt(mask))
            assertEquals(true, update.invoke(mask, topology, pressureOnly))
            GlStateManager._bindTexture(textureField.getInt(mask))
            glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, readback)
            assertEquals(expected, readback, "resource loss must restore the CPU mask")

            val dry = FloodedFluidClientCache.CachedSnapshot(floodingSnapshot().copy(streamSequence = 6))
            assertEquals(true, update.invoke(mask, topology, dry))
            upload.invoke(null, handles, 3, ship, mask, 0.0, 0.0, 0.0)
            val level = mockk<ClientLevel>()
            val prepare = maskType.declaredMethods.first { it.name == "prepare" }.apply { isAccessible = true }
            val hull = maskType.getDeclaredField("hull").apply { isAccessible = true }
            every { level.getBlockState(any()) } returns Blocks.AIR.defaultBlockState()
            FluidOcclusionRenderer.invalidateHull(7L)
            assertEquals(true, prepare.invoke(mask, level, topology, dry, true))
            assertTrue((hull.get(mask) as LongArray).isEmpty())
            val glass = BlockPos(-1, 0, 0)
            every { level.getBlockState(any()) } answers {
                if (firstArg<BlockPos>() == glass) Blocks.GLASS.defaultBlockState() else Blocks.AIR.defaultBlockState()
            }
            FluidOcclusionRenderer.invalidateHull(7L)
            assertEquals(true, prepare.invoke(mask, level, topology, dry, true))
            assertEquals(glass.asLong(), (hull.get(mask) as LongArray).single())

            val texture = textureField.getInt(mask)
            assertTrue(glIsTexture(texture))
            type.getDeclaredField("lastLevel").apply { isAccessible = true }.set(null, level)
            FluidOcclusionRenderer.disableAndCleanup(program, null)
            assertTrue(masks.get(7L) === mask)
            assertTrue(glIsTexture(texture))
            FluidOcclusionRenderer.onProgramClosed(program)
            assertFalse(glIsTexture(texture))
            assertTrue(masks.isEmpty())
        } finally {
            FluidOcclusionRenderer.clear()
            GlStateManager._activeTexture(GL_TEXTURE0)
            GlStateManager._bindTexture(0)
        }
    }

    private fun verifyWaterFieldRecenter() {
        val level = mockk<ClientLevel>(relaxed = true)
        val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        val cacheType = ClientChunkCache::class.java
        val chunks = unsafe.allocateInstance(cacheType) as ClientChunkCache
        val storage = cacheType.getDeclaredField("storage").apply { isAccessible = true }
        val constructor = storage.type.getDeclaredConstructor(cacheType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        storage.set(chunks, constructor.newInstance(chunks, 0))
        every { (level as Level).chunkSource } returns chunks
        val field = ExteriorFluidField()
        try {
            repeat(15) { assertFalse(field.update(level, BlockPos.ZERO)) }
            assertTrue(field.update(level, BlockPos.ZERO))
            val texture = field.texture()
            assertTrue(glIsTexture(texture))
            assertFalse(field.hasLava())
            assertEquals(GL_RG8, glGetTexLevelParameteri(GL_TEXTURE_3D, 0, GL_TEXTURE_INTERNAL_FORMAT))
            for (x in listOf(16, 0, -16, -32, -16)) {
                val camera = BlockPos(x, 0, 0)
                assertTrue(field.update(level, camera), "crossing a chunk boundary must keep the overlapping field visible")
                assertTrue(field.update(level, camera))
                assertEquals(texture, field.texture())
            }
            val distant = BlockPos(256, 0, -256)
            assertFalse(field.update(level, distant), "disjoint windows cannot reuse the previous field")
            repeat(14) { assertFalse(field.update(level, distant)) }
            assertTrue(field.update(level, distant))
            field.close()
            assertFalse(glIsTexture(texture))
        } finally { field.close() }
    }

    private fun verifyShaderPackReload() {
        val id = program(
            "#version 150\nvoid main() { gl_Position = vec4(0.0); }",
            "#version 150\nout vec4 color; void main() { color = vec4(1.0); }"
        )
        try {
            assertFalse(FluidOcclusionRenderer.supportsProgram(id))
            ShaderFluidFog.clear()
            val attached = IntArray(2)
            glGetAttachedShaders(id, null, attached)
            val fragment = attached.single { glGetShaderi(it, GL_SHADER_TYPE) == GL_FRAGMENT_SHADER }
            glShaderSource(fragment, """
                #version 150
                uniform float VsFluidOcclusionEnabled;
                out vec4 color;
                void main() { color = vec4(VsFluidOcclusionEnabled); }
            """.trimIndent())
            glCompileShader(fragment)
            assertEquals(GL_TRUE, glGetShaderi(fragment, GL_COMPILE_STATUS), glGetShaderInfoLog(fragment))
            glLinkProgram(id)
            assertEquals(GL_TRUE, glGetProgrami(id, GL_LINK_STATUS), glGetProgramInfoLog(id))
            assertTrue(FluidOcclusionRenderer.supportsProgram(id))
        } finally {
            FluidOcclusionRenderer.onProgramClosed(id)
            glDeleteProgram(id)
        }
    }

    private fun verifyBlissFog() {
        val blend = BlissFluidCompat::class.java.getDeclaredMethod("blendExteriorFog", String::class.java)
            .apply { isAccessible = true }
        val source = """
            #version 150
            #define texture2D texture
            #define fp10Dither(value, noise) value
            uniform int isEyeInWater;
            uniform bool sky;
            out vec4 color;
            vec4 BilateralUpscale_VLFOG() { return vec4(0.0, 0.0, 1.0, 0.0); }
            void main() {
                vec2 texcoord = gl_FragCoord.xy;
                float translucentMasks = 0.0;
                bool isWater = false;
                vec3 Background = vec3(texcoord / vec2(1.0) - vec2(0.5), 0.0);
                if (sky) {
                    gl_FragData[0].rgb = clamp(fp10Dither(Background, triangularize(noise_2)), 0.0, 65000.);
                } else {
                    gl_FragData[0].rgb = Background;
                    if(translucentMasks > 0.0){
                        vec4 vlBehingTranslucents = BilateralUpscale_VLFOG();
                        gl_FragData[0].rgb = gl_FragData[0].rgb * vlBehingTranslucents.a + vlBehingTranslucents.rgb;
                    }
                }
            }
        """.trimIndent()
        val patched = blend.invoke(null, source) as String
        val shader = program(resource("core/vs_exterior_fluid_fog.vsh"), patched.replace("gl_FragData[0]", "color"))
        try {
            glUseProgram(shader)
            glUniform1i(glGetUniformLocation(shader, "vs_ExteriorFogEnabled"), 1)
            glUniform1i(glGetUniformLocation(shader, "vs_ExteriorWaterPath"), 0)
            fun pixel(water: Float, lava: Float): List<Int> {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RG32F, 1, 1, 0, GL_RG, GL_FLOAT,
                    BufferUtils.createFloatBuffer(2).put(0, water).put(1, lava))
                glDrawArrays(GL_TRIANGLES, 0, 3)
                val rgb = BufferUtils.createByteBuffer(4)
                glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, rgb)
                assertEquals(GL_NO_ERROR, glGetError())
                return List(3) { rgb[it].toInt() and 255 }
            }
            for (sky in 0..1) {
                glUniform1i(glGetUniformLocation(shader, "sky"), sky)
                glUniform1i(glGetUniformLocation(shader, "isEyeInWater"), 0)
                assertEquals(listOf(0, 0, 255), pixel(1f, 0f))
                val lava = pixel(0f, 1f)
                assertTrue(lava[0] == 255 && lava[1] in 127..128 && lava[2] in 25..26)
                glUniform1i(glGetUniformLocation(shader, "isEyeInWater"), 2)
                assertEquals(listOf(0, 0, 0), pixel(0f, 1f))
            }
        } finally { glUseProgram(0); glDeleteProgram(shader) }
    }

    private fun verifyDerivativeViewport() {
        val fogDepth = DerivativeFluidCompat::class.java.getDeclaredMethod("fogDepth", String::class.java)
            .apply { isAccessible = true }
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, 16, 10, 0, GL_RED, GL_UNSIGNED_BYTE, 0L)
        val half = "vec4 scaleClip(vec4 p) { return vec4((p.xy - p.ww) * 0.5, p.zw); }"
        for ((scale, expected) in listOf("" to "16, 10, 8, 5", half to "8, 5, 4, 3")) {
            val source = fogDepth.invoke(null, scale) as String
            val viewport = source.substring(source.indexOf("ivec2 vs_FogViewport("))
            val shader = program(resource("core/vs_exterior_fluid_fog.vsh"), """
                #version 150
                uniform sampler2D depthtex0;
                out vec4 color;
                $scale
                $viewport
                void main() {
                    ivec4 actual = ivec4(vs_FogViewport(), vs_FogTileSize());
                    color = actual == ivec4($expected) ? vec4(1.0) : vec4(0.0);
                }
            """.trimIndent())
            try {
                glUseProgram(shader)
                glClearColor(0f, 0f, 0f, 1f)
                glClear(GL_COLOR_BUFFER_BIT)
                glDrawArrays(GL_TRIANGLES, 0, 3)
                val pixel = BufferUtils.createByteBuffer(4)
                glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
                assertEquals(255, pixel[0].toInt() and 255, "expected viewport and tile $expected")
            } finally { glUseProgram(0); glDeleteProgram(shader) }
        }
    }

    private fun verifyExteriorFog() {
        val shader = program(resource("core/vs_exterior_fluid_fog.vsh"),
            expandImports(resource("core/vs_exterior_fluid_fog.fsh")))
        val water = glGenTextures()
        val depth = glGenTextures()
        val vao = glGenVertexArrays()
        val overflow = FluidOcclusionOverflow()
        try {
            glBindVertexArray(vao)
            glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_CULL_FACE)
            glColorMask(true, true, true, true)
            glViewport(0, 0, 1, 1)
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, depth)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            verifyDerivativeViewport()
            verifyBlissFog()
            glUseProgram(shader)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_R32F, 1, 1, 0, GL_RED, GL_FLOAT,
                BufferUtils.createFloatBuffer(1).put(0, 0.5f))
            glActiveTexture(GL_TEXTURE1)
            glBindTexture(GL_TEXTURE_3D, water)
            glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            glUniform1i(glGetUniformLocation(shader, "SceneDepth"), 0)
            glUniform1i(glGetUniformLocation(shader, "WorldWater"), 1)
            glUniform1i(glGetUniformLocation(shader, "VsFluidOverflowMasks"), 3)
            glUniform1i(glGetUniformLocation(shader, "VsFluidOverflowDescriptors"), FluidOcclusionTextureState.DESCRIPTOR_UNIT)
            glUniform1i(glGetUniformLocation(shader, "VsFluidOverflowCount"), 0)
            glUniform1f(glGetUniformLocation(shader, "VsFluidOcclusionEnabled"), 0f)
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.5f, 2.5f)
            glUniform3f(glGetUniformLocation(shader, "WaterFogColor"), 0.1f, 0.2f, 0.3f)
            val matrix = BufferUtils.createFloatBuffer(16)
            Matrix4f().translation(0f, 0f, 10f).get(matrix)
            glUniformMatrix4fv(glGetUniformLocation(shader, "InverseViewProjection"), false, matrix)
            fun uploadFluid(height: Int, offset: Int = 0, start: Int = 6, lavaFrom: Int = 9) {
                val data = BufferUtils.createByteBuffer(16 * 16 * 16 * 2)
                for (z in start..8) for (y in 0..15) for (x in 0..15) {
                    val cell = x + 16 * (y + 16 * ((z + offset) % 16))
                    data.put(2 * cell + if (z >= lavaFrom) 1 else 0, height.toByte())
                }
                glUniform3f(glGetUniformLocation(shader, "WaterGridOffset"), 0f, 0f, offset.toFloat())
                glActiveTexture(GL_TEXTURE1)
                glBindTexture(GL_TEXTURE_3D, water)
                glTexImage3D(GL_TEXTURE_3D, 0, GL_RG8, 16, 16, 16, 0, GL_RG, GL_UNSIGNED_BYTE, data)
            }
            fun drawFog(): List<Double> {
                glDrawArrays(GL_TRIANGLES, 0, 3)
                val pixel = BufferUtils.createByteBuffer(4)
                glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
                assertEquals(GL_NO_ERROR, glGetError())
                return List(4) { (pixel.get(it).toInt() and 255) / 255.0 }
            }
            fun opacity() = drawFog()[3]
            uploadFluid(255)
            val strength = glGetUniformLocation(shader, "FogStrength")
            glUniform1f(strength, 1f)
            assertEquals(0.0, opacity(), 0.004, "open water has no exterior hull fog")
            val mask = FluidOcclusionMaskData.build(maskTopology(Triple(2, 2, 5)), null)!!
            val ship = mockk<ClientShip>(relaxed = true)
            every { ship.id } returns 7L
            every { ship.renderTransform.shipToWorld } returns Matrix4d()
            every { ship.renderTransform.worldToShip } returns Matrix4d()
            val entries = listOf(FluidOcclusionOverflow.Entry(ship, mask))
            overflow.update(entries, 2.5, 2.5, 2.5)
            overflow.bind(glGetUniformLocation(shader, "VsFluidOverflowMasks"),
                glGetUniformLocation(shader, "VsFluidOverflowDescriptors"),
                glGetUniformLocation(shader, "VsFluidOverflowCount"), 1)
            glUniform1f(glGetUniformLocation(shader, "VsFluidOcclusionEnabled"), 1f)
            assertEquals(0.0, opacity(), 0.004, "a dry cabin above the water must not fog a lake")
            uploadFluid(255, lavaFrom = 6)
            assertEquals(0.0, opacity(), 0.004, "an open lava lake in view must not trigger hull fog")
            uploadFluid(255, start = 5, lavaFrom = 6)
            assertEquals(0.0, opacity(), 0.004, "a masked water cell cannot start lava fog")
            uploadFluid(255, offset = 10, start = 5, lavaFrom = 5)
            val lava = drawFog()
            assertEquals(0.6, lava[0], 0.004)
            assertEquals(0.1, lava[1], 0.004)
            assertEquals(0.0, lava[2], 0.004)
            assertEquals(1.0, lava[3], 0.004)
            val mode = glGetUniformLocation(shader, "FogMode")
            glUniform1i(mode, 1)
            val path = drawFog()
            assertEquals(0.0, path[0], 0.004, "shader packs must not treat lava as water")
            assertEquals(1.0, path[1], 0.004)
            glUniform1i(mode, 2)
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, depth)
            for (alpha in listOf(0f, 0.5f, 1f)) {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RG32F, 1, 1, 0, GL_RG, GL_FLOAT,
                    BufferUtils.createFloatBuffer(2).put(0, 0.5f).put(1, alpha))
                val overlay = drawFog()
                assertEquals(lava.take(3), overlay.take(3))
                assertEquals(alpha.toDouble(), overlay[3], 0.004)
            }
            glUniform1i(mode, 0)
            glUniform1f(strength, 0f)
            assertEquals(0.0, opacity(), 0.004)
            glUniform1f(strength, 1f)
            uploadFluid(128, start = 5, lavaFrom = 5)
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.75f, 2.5f)
            assertEquals(0.0, opacity(), 0.004, "clear sight line above the lava")
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.25f, 2.5f)
            assertEquals(1.0, opacity(), 0.004)
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.5f, 2.5f)
            uploadFluid(255, start = 5)
            glUniform1f(strength, 0f)
            assertEquals(0.0, opacity(), 0.004)
            glUniform1f(strength, 0.5f)
            assertEquals(1.0 - exp(-1.5 * 0.075), opacity(), 0.008)
            glUniform1f(strength, 1f)
            assertEquals(1.0 - exp(-3.0 * 0.075), opacity(), 0.008)
            uploadFluid(255, 10, start = 5)
            assertEquals(1.0 - exp(-3.0 * 0.075), opacity(), 0.008,
                "water samples must remain correct across the circular texture boundary")
            uploadFluid(0)
            assertEquals(0.0, opacity(), 0.004, "an air cave below ocean level must remain clear")
            uploadFluid(128, start = 5)
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.75f, 2.5f)
            assertEquals(0.0, opacity(), 0.004, "ray is above the partial water surface")
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.25f, 2.5f)
            assertEquals(1.0 - exp(-3.0 * 0.075), opacity(), 0.008)
            uploadFluid(255)
            glUniform3f(glGetUniformLocation(shader, "CameraInWaterGrid"), 2.5f, 2.5f, 2.5f)
            val innerMask = FluidOcclusionMaskData.build(maskTopology(Triple(2, 2, 7)), null)!!
            val innerEntries = listOf(FluidOcclusionOverflow.Entry(ship, innerMask))
            overflow.update(innerEntries, 2.5, 2.5, 2.5)
            overflow.bind(glGetUniformLocation(shader, "VsFluidOverflowMasks"),
                glGetUniformLocation(shader, "VsFluidOverflowDescriptors"),
                glGetUniformLocation(shader, "VsFluidOverflowCount"), 1)
            glUniform1f(glGetUniformLocation(shader, "VsFluidOcclusionEnabled"), 1f)
            assertEquals(1.0 - exp(-0.075), opacity(), 0.008,
                "a camera outside the hull sees fog only in the water beyond the glass")

            val other = mockk<ClientShip>(relaxed = true)
            every { other.id } returns 8L
            every { other.renderTransform.shipToWorld } returns Matrix4d()
            every { other.renderTransform.worldToShip } returns Matrix4d()
            for (x in listOf(1, 2)) {
                val otherMask = FluidOcclusionMaskData.build(maskTopology(Triple(x, 2, 8)), null)!!
                overflow.update(listOf(FluidOcclusionOverflow.Entry(other, otherMask)) + innerEntries, 2.5, 2.5, 2.5)
                overflow.bind(glGetUniformLocation(shader, "VsFluidOverflowMasks"),
                    glGetUniformLocation(shader, "VsFluidOverflowDescriptors"),
                    glGetUniformLocation(shader, "VsFluidOverflowCount"), 2)
                val wet = if (x == 1) 1.0 else 0.0
                assertEquals(1.0 - exp(-wet * 0.075), opacity(), 0.008,
                    "count only the dry ship cells intersected by the ray")
            }
            val partial = FluidOcclusionMaskData.build(maskTopology(Triple(2, 2, 7)),
                maskFlooding(VsiFluidFloodedVoxel(2, 2, 7, 17, 192, 0)))!!
            overflow.update(listOf(FluidOcclusionOverflow.Entry(ship, partial)), 2.5, 2.5, 2.5)
            overflow.bind(glGetUniformLocation(shader, "VsFluidOverflowMasks"),
                glGetUniformLocation(shader, "VsFluidOverflowDescriptors"),
                glGetUniformLocation(shader, "VsFluidOverflowCount"), 1)
            assertEquals(0.0, opacity(), 0.004,
                "crossing only the submerged part of a partially filled cell leaves the surface visible")

            uploadFluid(255, start = 5)
            val shifted = mockk<ClientShip>(relaxed = true)
            every { shifted.id } returns 9L
            every { shifted.renderTransform.shipToWorld } returns Matrix4d().translation(0.0, 0.0, -0.5)
            every { shifted.renderTransform.worldToShip } returns Matrix4d().translation(0.0, 0.0, 0.5)
            val overlapping = listOf(
                FluidOcclusionOverflow.Entry(other, innerMask),
                FluidOcclusionOverflow.Entry(shifted, innerMask),
                FluidOcclusionOverflow.Entry(ship, mask)
            )
            for (order in listOf(overlapping, overlapping.reversed())) {
                overflow.update(order, 2.5, 2.5, 2.5)
                overflow.bind(glGetUniformLocation(shader, "VsFluidOverflowMasks"),
                    glGetUniformLocation(shader, "VsFluidOverflowDescriptors"),
                    glGetUniformLocation(shader, "VsFluidOverflowCount"), order.size)
                assertEquals(1.0 - exp(-1.5 * 0.075), opacity(), 0.008,
                    "overlapping dry cells exclude water once and preserve the half-block gap in either order")
            }
        } finally {
            overflow.close()
            glDeleteTextures(water); glDeleteTextures(depth)
            glDeleteVertexArrays(vao); glDeleteProgram(shader)
            glActiveTexture(GL_TEXTURE0)
        }
    }

    private fun setMatrix(program: Int, matrix: Matrix4f) {
        val buffer = BufferUtils.createFloatBuffer(16)
        matrix.get(buffer)
        glUniformMatrix4fv(glGetUniformLocation(program, "WorldToShip"), false, buffer)
    }

    private fun verifyOverflowRendering(fragment: String, renderer: String = "vanilla") {
        val vertex = """
            #version 150
            uniform vec3 TestPoint;
            uniform vec2 TestUv;
            out float vertexDistance;
            out vec4 vertexColor;
            out vec2 texCoord0;
            out vec4 normal;
            out vec3 valkyrienair_CamRelPos;
            out vec2 v_VsLightCoordRaw;
            out vec3 v_VsWorldNormal;
            void main() {
                vec2 p = gl_VertexID == 0 ? vec2(-1.0, -1.0) :
                    (gl_VertexID == 1 ? vec2(3.0, -1.0) : vec2(-1.0, 3.0));
                gl_Position = vec4(p, 0.0, 1.0);
                vertexDistance = 0.0; vertexColor = vec4(1.0); texCoord0 = TestUv;
                normal = vec4(0.0, 1.0, 0.0, 0.0); v_VsWorldNormal = normal.xyz;
                valkyrienair_CamRelPos = TestPoint; v_VsLightCoordRaw = vec2(0.5);
            }
        """.trimIndent()
        val compact = renderer != "vanilla"
        val directSlots = 0
        val compactVertex = vertex.replace("uniform vec3 TestPoint;", """
            uniform vec3 TestPoint;
            vec3 _vert_position;
            vec3 u_RegionOffset = vec3(0.0);
            uint _draw_id = 0u;
            vec2 _vert_tex_diffuse_coord;
            vec3 _get_draw_translation(uint id) { return vec3(0.0); }
            vec4 getVertexPosition() { return vec4(_vert_position, 1.0); }
        """).replace("vec2 p = gl_VertexID", """
            _vert_position = TestPoint;
            _vert_tex_diffuse_coord = TestUv;
            vec2 p = gl_VertexID
        """)
        val compactFragment = """
            #version 150
            out vec4 fragColor;
            void main(void) { fragColor = vec4(1.0); }
        """.trimIndent()
        val shader = if (compact) program(FluidOcclusionShader.vertex(compactVertex, renderer == "iris"),
            FluidOcclusionShader.fragment(compactFragment)) else program(vertex, expandImports(fragment))
        val level = mockk<ClientLevel>()
        val world = mockk<VsiClientShipWorld>(relaxed = true)
        val minecraft = mockk<Minecraft>()
        val sprite = mockk<TextureAtlasSprite>()
        val ships = mutableListOf<ClientShip>()
        val snapshots = mutableMapOf<Long, VsiFluidGameplaySnapshot>()
        val poses = mutableMapOf<Long, Matrix4d>()
        val queries = mutableMapOf<Long, Vector3d>()
        val oldEnabled = VSGameConfig.CLIENT.renderFluidOcclusion
        val white = glGenTextures()
        val vao = glGenVertexArrays()
        mockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")
        mockkStatic(Minecraft::class)
        every { level.dimensionId } returns "test:primary"
        every { level.shipObjectWorld } returns world
        every { level.getBlockState(any()) } returns Blocks.AIR.defaultBlockState()
        every { Minecraft.getInstance() } returns minecraft
        val atlas = mockk<Function<ResourceLocation, TextureAtlasSprite>>()
        every { atlas.apply(any()) } returns sprite
        every { minecraft.getTextureAtlas(any()) } returns atlas
        every { sprite.u0 } returns 0.4f; every { sprite.v0 } returns 0f
        every { sprite.u1 } returns 0.6f; every { sprite.v1 } returns 1f
        for ((name, u) in listOf("lava_still" to 0.1f, "lava_flow" to 0.8f)) {
            val lava = mockk<TextureAtlasSprite>()
            every { lava.u0 } returns u; every { lava.v0 } returns 0f
            every { lava.u1 } returns u + 0.1f; every { lava.v1 } returns 1f
            every { atlas.apply(ResourceLocation("minecraft", "block/$name")) } returns lava
        }
        every { world.loadedShips.iterator() } answers { ships.iterator() }
        every { world.getFluidGameplaySnapshot(any()) } answers { snapshots[firstArg()] }
        fun add(id: Long, transform: Matrix4d, fill: Int = 0) {
            val ship = mockk<ClientShip>(relaxed = true)
            every { ship.id } returns id
            every { ship.chunkClaimDimension } returns "test:primary"
            every { ship.renderTransform.shipToWorld } answers { poses.getValue(id) }
            every { ship.renderTransform.worldToShip } answers { Matrix4d(poses.getValue(id)).invert() }
            every { ship.renderAABB } answers {
                val p = poses.getValue(id).transformPosition(0.5, 0.5, 0.5, Vector3d())
                AABBd(p.x - 1, p.y - 1, p.z - 1, p.x + 1, p.y + 1, p.z + 1)
            }
            poses[id] = transform
            queries[id] = transform.transformPosition(0.5, 0.75, 0.5, Vector3d())
            ships += ship
            snapshots[id] = gameplaySnapshot(topologySnapshot().copy(bodyId = id), floodingSnapshot(
                *if (fill > 0) arrayOf(VsiFluidFloodedVoxel(0, 0, 0, 17, fill, 0)) else emptyArray()
            ).copy(bodyId = id))
        }
        fun bindProgram(p: Int) {
            glUseProgram(p)
            glUniform1i(glGetUniformLocation(p, "Sampler0"), 0)
            glUniform1i(glGetUniformLocation(p, "Sampler2"), 1)
            glUniform1i(glGetUniformLocation(p, "u_VsShipEmitters"), 12)
            glUniform1i(glGetUniformLocation(p, "u_VsShipShadowMap"), 14)
            glUniform1i(glGetUniformLocation(p, "u_VsShipShadowCompare"), 15)
            glUniform1i(glGetUniformLocation(p, "u_VsShipGlowEnabled"), 0)
            glUniform4f(glGetUniformLocation(p, "ColorModulator"), 1f, 1f, 1f, 1f)
            glUniform1f(glGetUniformLocation(p, "FogStart"), 1f)
            glUniform1f(glGetUniformLocation(p, "FogEnd"), 2f)
            glUniform2f(glGetUniformLocation(p, "TestUv"), 0.5f, 0.5f)
            FluidOcclusionRenderer.setupForProgram(p, level, 0.0, 0.0, 0.0)
        }
        fun pixel(p: Int, point: Vector3d, dry: Boolean) {
            glUniform3f(glGetUniformLocation(p, "TestPoint"), point.x.toFloat(), point.y.toFloat(), point.z.toFloat())
            glClearColor(0f, 0f, 1f, 1f); glClear(GL_COLOR_BUFFER_BIT)
            glDrawArrays(GL_TRIANGLES, 0, 3)
            val bytes = BufferUtils.createByteBuffer(4)
            glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, bytes)
            assertEquals(if (dry) 0 else 255, bytes[0].toInt() and 255, "full production shader at $point")
            assertEquals(GL_NO_ERROR, glGetError())
        }
        try {
            VSGameConfig.CLIENT.renderFluidOcclusion = true
            FluidOcclusionRenderer.clear()
            FloodedFluidClientCache.clear(); FluidTopologyClientCache.clear()
            glBindVertexArray(vao); glViewport(0, 0, 1, 1)
            GlStateManager._activeTexture(GL_TEXTURE0)
            GlStateManager._bindTexture(white)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            val whitePixel = BufferUtils.createByteBuffer(4).put(byteArrayOf(-1, -1, -1, -1)).flip()
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, whitePixel)
            // Nine closer hulls are behind the sampled scene. They must not consume all masking capacity.
            for (id in 1L..9L) add(id, Matrix4d().translation(-id.toDouble() - 2, 0.0, 0.0))
            for (id in 10L..40L) add(id, Matrix4d().translation(id * 3.0, 0.0, 0.0), if (id == 40L) 128 else 0)
            bindProgram(shader)
            assertEquals(40 - directSlots, glGetUniformi(shader, glGetUniformLocation(shader, "VsFluidOverflowCount")))
            for (point in queries.values) pixel(shader, point, true)
            val otherDimension = ships.first()
            every { otherDimension.chunkClaimDimension } returns "test:other"
            bindProgram(shader)
            pixel(shader, queries.getValue(otherDimension.id), false)
            every { otherDimension.chunkClaimDimension } returns "test:primary"
            bindProgram(shader)
            pixel(shader, Vector3d(120.5, 0.25, 0.5), false)
            pixel(shader, Vector3d(9000.0, 0.75, 0.5), false)

            assertEquals(-1, glGetUniformLocation(shader, "VsFluidOcclusionMask0"))
            for (u in listOf(0.15f, 0.85f)) {
                glUniform2f(glGetUniformLocation(shader, "TestUv"), u, 0.5f)
                pixel(shader, queries.getValue(1), true)
                pixel(shader, Vector3d(120.5, 0.25, 0.5), false)
            }
            glUniform2f(glGetUniformLocation(shader, "TestUv"), 0.3f, 0.5f)
            pixel(shader, queries.getValue(1), false)
            VSGameConfig.CLIENT.renderFluidOcclusion = false
            bindProgram(shader)
            glUniform2f(glGetUniformLocation(shader, "TestUv"), 0.15f, 0.5f)
            pixel(shader, queries.getValue(1), false)
            VSGameConfig.CLIENT.renderFluidOcclusion = true
            bindProgram(shader)
            pixel(shader, queries.getValue(1), true)

            // Optional independent before/after reproduction using the exact archived production shader.
            System.getenv("FLUID_MASK_BASELINE_SHADER")?.let { source ->
                val baseline = program(vertex, expandImports(File(source).readText()))
                try {
                    bindProgram(baseline)
                    pixel(baseline, queries.getValue(40), false)
                    println("Archived nine-slot shader reproduced visible world water in hull40")
                    if (System.getenv("FLUID_MASK_BENCHMARK") == "true") {
                        val overflowShips = ships.filter { it.id > 9 }
                        ships.removeAll(overflowShips.toSet())
                        try {
                            benchmarkDirectShaders(baseline, shader, ::bindProgram,
                                listOf(queries.getValue(1), queries.getValue(9), Vector3d(500.0, 0.75, 0.5)))
                        } finally { ships.addAll(overflowShips) }
                    }
                } finally {
                    FluidOcclusionRenderer.onProgramClosed(baseline); glDeleteProgram(baseline)
                }
                bindProgram(shader)
                pixel(shader, queries.getValue(40), true)
            }

            // Pose-only changes must update descriptors without depending on new fluid sequences.
            poses[40] = Matrix4d().translation(160.0, 3.0, 7.0).rotateXYZ(0.2, 0.6, 0.4).scale(0.5, 2.0, 1.5)
            bindProgram(shader)
            pixel(shader, poses.getValue(40).transformPosition(0.5, 0.25, 0.5, Vector3d()), false)
            pixel(shader, poses.getValue(40).transformPosition(0.5, 0.75, 0.5, Vector3d()), true)
            // Fill-only change, then removal and reassignment of the direct slots.
            snapshots[40] = gameplaySnapshot(topologySnapshot().copy(bodyId = 40),
                floodingSnapshot().copy(bodyId = 40, streamSequence = 5))
            bindProgram(shader)
            pixel(shader, poses.getValue(40).transformPosition(0.5, 0.25, 0.5, Vector3d()), true)
            ships.removeIf { it.id <= 9 || it.id == 20L }
            bindProgram(shader)
            pixel(shader, queries.getValue(20), false)
            pixel(shader, queries.getValue(19), true)

            for (id in 41L..310L) add(id, Matrix4d().translation(id * 3.0, 0.0, 0.0))
            // A sparse16M-cell mask spans pages and contains an unsigned high-index partial record.
            add(1000, Matrix4d().translation(10000.0, 0.0, 0.0))
            snapshots[1000] = gameplaySnapshot(topologySnapshot().copy(bodyId = 1000, totalDomainVoxelCount = 2, voxels = listOf(
                VsiFluidTopologyVoxel(0, 0, 0, 1), VsiFluidTopologyVoxel(255, 255, 255, 1))),
                floodingSnapshot(VsiFluidFloodedVoxel(255, 255, 255, 17, 128, 0)).copy(bodyId = 1000))
            bindProgram(shader)
            assertEquals(ships.size - directSlots, glGetUniformi(shader, glGetUniformLocation(shader, "VsFluidOverflowCount")))
            pixel(shader, queries.getValue(310), true)
            pixel(shader, Vector3d(10255.5, 255.25, 255.5), false)
            pixel(shader, Vector3d(10255.5, 255.75, 255.5), true)
            pixel(shader, Vector3d(10254.5, 255.75, 255.5), false)
            pixel(shader, Vector3d(10000.5, 0.5, 0.5), true)

            val overflowField = FluidOcclusionRenderer::class.java.getDeclaredField("OVERFLOW").apply { isAccessible = true }
            val overflow = overflowField.get(null)
            val textureFields = listOf("maskTexture", "descriptorTexture").map {
                FluidOcclusionOverflow::class.java.getDeclaredField(it).apply { isAccessible = true }
            }
            val ownedTextures = textureFields.map { it.getInt(overflow) }
            assertTrue(ownedTextures.all { glIsTexture(it) })
            val uploadedField = FluidOcclusionOverflow::class.java.getDeclaredField("uploaded").apply { isAccessible = true }
            val layoutField = FluidOcclusionOverflow::class.java.getDeclaredField("layout").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val uploaded = uploadedField.get(overflow) as Array<FluidOcclusionMaskData>
            verifyAtlasBytes(ownedTextures[0], layoutField.get(overflow) as FluidOcclusionOverflow.Layout, uploaded)
            for (texture in ownedTextures) glDeleteTextures(texture)
            bindProgram(shader)
            pixel(shader, Vector3d(10255.5, 255.75, 255.5), true)
            val rebuiltTextures = textureFields.map { it.getInt(overflow) }
            FluidOcclusionRenderer.onProgramClosed(shader)
            assertTrue(rebuiltTextures.none { glIsTexture(it) })
            bindProgram(shader)
            pixel(shader, queries.getValue(310), true)
            FluidOcclusionRenderer.clear()
            assertTrue(textureFields.all { it.getInt(overflow) == 0 })
            // Empty overflow and the disabled path must still set distinct sampler units.
            ships.clear()
            bindProgram(shader)
            pixel(shader, queries.getValue(310), false)
            FluidOcclusionRenderer.disableForProgram(shader)
            pixel(shader, queries.getValue(310), false)
            verifyOverflowState(ships = listOf(FluidOcclusionOverflow.Entry(
                mockk<ClientShip>(relaxed = true) {
                    every { renderTransform.shipToWorld } returns Matrix4d()
                    every { renderTransform.worldToShip } returns Matrix4d()
                }, FluidOcclusionMaskDataTest.largeSparseMask())))
            println("$renderer GPU checks passed: 301 ships, page-spanning byte readback, partial fills, transforms, membership, resources and GL state")
        } finally {
            FluidOcclusionRenderer.clear()
            FloodedFluidClientCache.clear(); FluidTopologyClientCache.clear()
            VSGameConfig.CLIENT.renderFluidOcclusion = oldEnabled
            unmockkStatic(Minecraft::class)
            unmockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")
            GlStateManager._activeTexture(GL_TEXTURE0); GlStateManager._bindTexture(0)
            glDeleteTextures(white); glDeleteVertexArrays(vao); glDeleteProgram(shader)
        }
    }

    private fun verifyAtlasBytes(texture: Int, layout: FluidOcclusionOverflow.Layout, masks: Array<FluidOcclusionMaskData>) {
        val active = glGetInteger(GL_ACTIVE_TEXTURE)
        try {
            glActiveTexture(GL_TEXTURE0 + FluidOcclusionOverflow.MASK_UNIT)
            glBindTexture(GL_TEXTURE_2D_ARRAY, texture)
            val bytes = BufferUtils.createByteBuffer(layout.width() * layout.pageHeight() * layout.layers() * 4)
            glGetTexImage(GL_TEXTURE_2D_ARRAY, 0, GL_RGBA, GL_UNSIGNED_BYTE, bytes)
            for ((index, data) in masks.withIndex()) {
                val actual = ByteArray(data.bytes.capacity())
                val expected = ByteArray(actual.size)
                bytes.position(layout.offsets()[index] * 4); bytes.get(actual)
                data.bytes.duplicate().get(expected)
                assertArrayEquals(expected, actual, "atlas mask $index")
            }
            assertEquals(GL_NO_ERROR, glGetError())
        } finally { glActiveTexture(active) }
    }

    private fun verifyOverflowState(ships: List<FluidOcclusionOverflow.Entry>) {
        val overflow = FluidOcclusionOverflow()
        val keys = intArrayOf(GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH, GL_UNPACK_SKIP_ROWS,
            GL_UNPACK_SKIP_PIXELS, GL_UNPACK_IMAGE_HEIGHT, GL_UNPACK_SKIP_IMAGES)
        val initial = keys.map { glGetInteger(it) }
        val values = intArrayOf(8, 17, 3, 5, 19, 2)
        val unpack = glGenBuffers()
        val units = intArrayOf(4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
        val sentinels = IntArray(units.size) { glGenTextures() }
        val samplers = IntArray(units.size) { glGenSamplers() }
        val active = glGetInteger(GL_ACTIVE_TEXTURE)
        try {
            for (index in units.indices) {
                glActiveTexture(GL_TEXTURE0 + units[index])
                glBindTexture(if (units[index] >= 14) GL_TEXTURE_2D_ARRAY else GL_TEXTURE_BUFFER, sentinels[index])
                glBindSampler(units[index], samplers[index])
            }
            glActiveTexture(GL_TEXTURE0 + 11)
            for (index in keys.indices) glPixelStorei(keys[index], values[index])
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack)
            glBufferData(GL_PIXEL_UNPACK_BUFFER, 128L, GL_STATIC_DRAW)
            overflow.update(ships, 1.0, 2.0, 3.0)
            val program = glGetInteger(GL_CURRENT_PROGRAM)
            overflow.bind(glGetUniformLocation(program, "VsFluidOverflowMasks"),
                glGetUniformLocation(program, "VsFluidOverflowDescriptors"),
                glGetUniformLocation(program, "VsFluidOverflowCount"), ships.size)
            assertEquals(GL_TEXTURE0 + 11, glGetInteger(GL_ACTIVE_TEXTURE))
            assertEquals(unpack, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING))
            for (index in keys.indices) assertEquals(values[index], glGetInteger(keys[index]))
            for (index in units.indices) {
                glActiveTexture(GL_TEXTURE0 + units[index])
                assertEquals(sentinels[index], glGetInteger(if (units[index] >= 14)
                    GL_TEXTURE_BINDING_2D_ARRAY else GL_TEXTURE_BINDING_BUFFER), "texture unit ${units[index]}")
                assertEquals(samplers[index], glGetInteger(GL_SAMPLER_BINDING), "sampler unit ${units[index]}")
            }
            val textureField = FluidOcclusionOverflow::class.java.getDeclaredField("maskTexture").apply { isAccessible = true }
            val layoutField = FluidOcclusionOverflow::class.java.getDeclaredField("layout").apply { isAccessible = true }
            verifyAtlasBytes(textureField.getInt(overflow), layoutField.get(overflow) as FluidOcclusionOverflow.Layout,
                ships.map { it.data() }.toTypedArray())
            // A failed replacement must remain retryable even when the descriptor dimensions are unchanged.
            val descriptorField = FluidOcclusionOverflow::class.java.getDeclaredField("descriptorTexture").apply { isAccessible = true }
            glDeleteTextures(descriptorField.getInt(overflow))
            mockkStatic(org.lwjgl.opengl.GL11::class)
            try {
                every { glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH) } returns 0
                assertThrows(IllegalStateException::class.java) { overflow.update(ships, 1.0, 2.0, 3.0) }
                assertEquals(0, descriptorField.getInt(overflow))
            } finally { unmockkStatic(org.lwjgl.opengl.GL11::class) }
            overflow.update(ships, 1.0, 2.0, 3.0)
            assertTrue(glIsTexture(descriptorField.getInt(overflow)))
            assertEquals(unpack, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING))
            for (index in keys.indices) assertEquals(values[index], glGetInteger(keys[index]))
            assertEquals(GL_NO_ERROR, glGetError())
        } finally {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0); glDeleteBuffers(unpack)
            for (index in keys.indices) glPixelStorei(keys[index], initial[index])
            overflow.close()
            for (index in units.indices) { glBindSampler(units[index], 0); glDeleteSamplers(samplers[index]) }
            for (texture in sentinels) glDeleteTextures(texture)
            glActiveTexture(active)
        }
    }

    private fun benchmarkDirectShaders(before: Int, after: Int, bind: (Int) -> Unit, points: List<Vector3d>) {
        val framebuffer = glGenFramebuffers()
        val texture = glGenTextures()
        val active = glGetInteger(GL_ACTIVE_TEXTURE)
        glActiveTexture(GL_TEXTURE0 + 15)
        val previousTexture = glGetInteger(GL_TEXTURE_BINDING_2D)
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 512, 512, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L)
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER))
        glBindTexture(GL_TEXTURE_2D, previousTexture); glActiveTexture(active)
        glViewport(0, 0, 512, 512)
        fun measure(program: Int, point: Vector3d): Double {
            bind(program)
            glUniform3f(glGetUniformLocation(program, "TestPoint"), point.x.toFloat(), point.y.toFloat(), point.z.toFloat())
            glFinish()
            val start = System.nanoTime()
            repeat(4000) { glDrawArrays(GL_TRIANGLES, 0, 3) }
            glFinish()
            return (System.nanoTime() - start) / 1e6
        }
        try {
            for ((scenario, point) in points.withIndex()) {
                repeat(2) { measure(before, point); measure(after, point) }
                repeat(8) { pair ->
                    val order = if (pair % 2 == 0) listOf(before, after) else listOf(after, before)
                    for (program in order) println("Fluid GPU pair scenario=$scenario pair=$pair side=${if (program == before) "before" else "after"} ms=${measure(program, point)}")
                }
            }
            assertEquals(GL_NO_ERROR, glGetError())
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glDeleteFramebuffers(framebuffer); glDeleteTextures(texture)
            glViewport(0, 0, 1, 1)
        }
    }

    private fun assertPixel(program: Int, x: Float, y: Float, z: Float, dry: Boolean) {
        glUniform3f(glGetUniformLocation(program, "TestPoint"), x, y, z)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        val pixel = BufferUtils.createByteBuffer(4)
        glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
        assertEquals(if (dry) 255 else 0, pixel.get(0).toInt() and 255, "pixel at $x, $y, $z")
    }

    private fun verifyMaterialInterfaces() {
        val shader = program("""
            #version 150
            uniform int Reverse;
            uniform int Interface;
            uniform vec4 TestColor;
            flat out int vs_FluidInterface;
            out float vertexDistance;
            out vec4 vertexColor;
            out vec2 texCoord0;
            out vec4 normal;
            out vec3 valkyrienair_CamRelPos;
            out vec2 v_VsLightCoordRaw;
            out vec3 v_VsWorldNormal;
            void main() {
                int i = Reverse != 0 ? 2 - gl_VertexID : gl_VertexID;
                vec2 p = i == 0 ? vec2(-1.0, -1.0) : (i == 1 ? vec2(3.0, -1.0) : vec2(-1.0, 3.0));
                gl_Position = vec4(p, 0.0, 1.0);
                vs_FluidInterface = Interface;
                vertexDistance = 0.0;
                vertexColor = TestColor;
                texCoord0 = vec2(0.5);
                normal = vec4(0.0, 0.0, 1.0, 0.0);
                valkyrienair_CamRelPos = vec3(0.0);
                v_VsLightCoordRaw = vec2(0.5);
                v_VsWorldNormal = vec3(0.0, 0.0, 1.0);
            }
        """.trimIndent(), expandImports(resource("core/vs_retained_fluid.fsh")))
        val vao = glGenVertexArrays()
        val texture = glGenTextures()
        try {
            glBindVertexArray(vao)
            glUseProgram(shader)
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                BufferUtils.createByteBuffer(4).putInt(-1).flip())
            glUniform1i(glGetUniformLocation(shader, "Sampler2"), 2)
            FluidOcclusionRenderer.disableForProgram(shader)
            org.valkyrienskies.mod.common.render.light.VsShipWorldLightTerrainUniforms.disableForProgram(shader)
            glUniform4f(glGetUniformLocation(shader, "ColorModulator"), 1f, 1f, 1f, 1f)
            glUniform1f(glGetUniformLocation(shader, "FogStart"), 10f)
            glUniform1f(glGetUniformLocation(shader, "FogEnd"), 20f)
            glViewport(0, 0, 1, 1)
            glDisable(GL_CULL_FACE)
            glDisable(GL_BLEND)
            glDisable(GL_DEPTH_TEST)
            fun draw(reverse: Int) {
                glUniform1i(glGetUniformLocation(shader, "Reverse"), reverse)
                glUniform4f(glGetUniformLocation(shader, "TestColor"), 1f - reverse, 1f - reverse, reverse.toFloat(), 1f)
                glDrawArrays(GL_TRIANGLES, 0, 3)
            }
            for (view in 0..1) {
                glFrontFace(if (view == 0) GL_CCW else GL_CW)
                for (order in listOf(listOf(0, 1), listOf(1, 0))) {
                    glClearColor(0f, 0f, 0f, 1f)
                    glClear(GL_COLOR_BUFFER_BIT)
                    glUniform1i(glGetUniformLocation(shader, "Interface"), 1)
                    order.forEach(::draw)
                    val pixel = BufferUtils.createByteBuffer(4)
                    glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
                    assertEquals(if (view == 0) 255 else 0, pixel[0].toInt() and 255, "view=$view order=$order")
                    assertEquals(if (view == 1) 255 else 0, pixel[2].toInt() and 255, "view=$view order=$order")
                }
                glUniform1i(glGetUniformLocation(shader, "Interface"), 0)
                draw(1 - view)
                val pixel = BufferUtils.createByteBuffer(4)
                glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
                assertEquals(255, pixel[if (view == 0) 2 else 0].toInt() and 255, "Exterior back face must remain visible")
            }
            assertEquals(GL_NO_ERROR, glGetError())
        } finally {
            glFrontFace(GL_CCW)
            glUseProgram(0)
            glDeleteProgram(shader)
            glDeleteTextures(texture)
            glBindVertexArray(0)
            glDeleteVertexArrays(vao)
        }
    }

    private fun verifyShadingSamplerIsolation() {
        val sources = listOf(
            "rendertype_solid" to "rendertype_solid",
            "rendertype_translucent" to "rendertype_translucent",
            "rendertype_ship_translucent" to "rendertype_ship_translucent",
            "vs_retained_fluid" to "vs_retained_fluid",
            "rendertype_ship_batched_translucent" to "rendertype_ship_batched_solid",
        )
        val shadow = org.valkyrienskies.mod.common.render.light.ShipShadowMap()
        val layout = org.valkyrienskies.mod.common.render.light.ShipShadowMapLayout()
        layout.update(0.0, 0.0, 0.0, -1.0, 1.0, 2)
        try {
            shadow.render(BufferUtils.createByteBuffer(0), 0, layout)
            for ((vertex, fragment) in sources) {
                val shader = program(expandImports(resource("core/$vertex.vsh")),
                    expandImports(resource("core/$fragment.fsh")))
                try {
                    glUseProgram(shader)
                    for ((name, unit) in mapOf("Sampler0" to 0, "Sampler2" to 2, "ShipTransforms" to 4,
                        "u_VsLightSections" to 6, "u_VsLightLut" to 7, "u_VsShipEmitters" to 12)) {
                        glUniform1i(glGetUniformLocation(shader, name), unit)
                    }
                    shadow.bind(shader, layout, true)
                    FluidOcclusionRenderer.disableForProgram(shader)
                    assertTrue(glGetUniformLocation(shader, "u_VsShipShadowMap") >= 0, vertex)
                    val maskLocation = glGetUniformLocation(shader, "VsFluidOverflowMasks")
                    if (maskLocation >= 0) {
                        val maskUnit = glGetUniformi(shader, maskLocation)
                        assertNotEquals(glGetUniformi(shader, glGetUniformLocation(shader, "u_VsShipShadowMap")),
                            maskUnit, "$vertex fluid atlas must not overwrite shadow depth")
                    }
                    val descriptorLocation = glGetUniformLocation(shader, "VsFluidOverflowDescriptors")
                    if (descriptorLocation >= 0) {
                        assertEquals(FluidOcclusionTextureState.DESCRIPTOR_UNIT, glGetUniformi(shader, descriptorLocation))
                        assertNotEquals(4, glGetUniformi(shader, descriptorLocation), "batched transforms own unit 4")
                    }
                    org.valkyrienskies.mod.common.render.light.VsShipWorldLightTerrainUniforms.disableForProgram(shader)
                    assertEquals(14, glGetUniformi(shader, glGetUniformLocation(shader, "u_VsShipShadowMap")))
                    assertEquals(15, glGetUniformi(shader, glGetUniformLocation(shader, "u_VsShipShadowCompare")))
                    glValidateProgram(shader)
                    assertEquals(GL_TRUE, glGetProgrami(shader, GL_VALIDATE_STATUS),
                        "$vertex: ${glGetProgramInfoLog(shader)}")
                    assertEquals(GL_NO_ERROR, glGetError())
                } finally { FluidOcclusionRenderer.onProgramClosed(shader); glDeleteProgram(shader) }
            }
        } finally {
            shadow.close()
            glBindSampler(15, 0)
            glActiveTexture(GL_TEXTURE0)
        }
    }
    private fun verifyIrisSamplerReservation() {
        val vertex = """
            #version 150
            in vec3 Position;
            out vec3 vs_fluidCameraRelative;
            out vec2 vs_fluidUv;
            void main() {
                gl_Position = vec4(Position, 1.0);
                vs_fluidCameraRelative = Position;
                vs_fluidUv = Position.xy;
            }
        """.trimIndent()
        val fragment = "#version 150\nout vec4 color;\nvoid main() { color = vec4(1.0); }"
        val masked = program(vertex, FluidOcclusionShader.fragment(fragment))
        val plain = program(vertex, fragment)
        val method = Class.forName("org.valkyrienskies.mod.mixin.mod_compat.iris.MixinFluidProgramSamplers")
            .declaredMethods.single { it.name.contains("reserveFluidSamplers") }.apply { isAccessible = true }
        try {
            val reserved = setOf(0, 1, 2, 7)
            @Suppress("UNCHECKED_CAST")
            val result = method.invoke(null, reserved, masked, reserved) as Set<Int>
            assertEquals(setOf(0, 1, 2, 3, 5, 7), result)
            assertEquals(setOf(0, 1, 2, 7), reserved)
            assertSame(reserved, method.invoke(null, reserved, plain, reserved))
        } finally { glDeleteProgram(masked); glDeleteProgram(plain) }
    }

    private fun verifyTerrainTextureState() {
        val active = glGetInteger(GL_ACTIVE_TEXTURE)
        val mask = glGenTextures()
        val descriptor = glGenTextures()
        val sampler = glGenSamplers()
        try {
            glActiveTexture(GL_TEXTURE0 + FluidOcclusionTextureState.MASK_UNIT)
            glBindTexture(GL_TEXTURE_2D_ARRAY, mask)
            glBindSampler(FluidOcclusionTextureState.MASK_UNIT, sampler)
            glActiveTexture(GL_TEXTURE0 + FluidOcclusionTextureState.DESCRIPTOR_UNIT)
            glBindTexture(GL_TEXTURE_2D, descriptor)
            glBindSampler(FluidOcclusionTextureState.DESCRIPTOR_UNIT, sampler)
            glActiveTexture(GL_TEXTURE0 + 2)
            FluidOcclusionTextureState().use {
                assertEquals(GL_TEXTURE0 + 2, glGetInteger(GL_ACTIVE_TEXTURE))
                glActiveTexture(GL_TEXTURE0 + FluidOcclusionTextureState.MASK_UNIT)
                assertEquals(0, glGetInteger(GL_SAMPLER_BINDING))
                glBindTexture(GL_TEXTURE_2D_ARRAY, 0)
                glActiveTexture(GL_TEXTURE0 + FluidOcclusionTextureState.DESCRIPTOR_UNIT)
                assertEquals(0, glGetInteger(GL_SAMPLER_BINDING))
                glBindTexture(GL_TEXTURE_2D, 0)
            }
            assertEquals(descriptor, glGetInteger(GL_TEXTURE_BINDING_2D))
            assertEquals(sampler, glGetInteger(GL_SAMPLER_BINDING))
            glActiveTexture(GL_TEXTURE0 + FluidOcclusionTextureState.MASK_UNIT)
            assertEquals(mask, glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY))
            assertEquals(sampler, glGetInteger(GL_SAMPLER_BINDING))
            assertEquals(GL_NO_ERROR, glGetError())
        } finally {
            glBindSampler(FluidOcclusionTextureState.MASK_UNIT, 0)
            glBindSampler(FluidOcclusionTextureState.DESCRIPTOR_UNIT, 0)
            glDeleteSamplers(sampler); glDeleteTextures(mask); glDeleteTextures(descriptor)
            glActiveTexture(active)
        }
    }

    private fun verifyInstalledTerrainShaders() {
        val jars = System.getenv("VS_FLUID_RENDERER_JARS") ?: return
        val root = System.getenv("VS_FLUID_SOURCE_ROOT")?.let { File(it) }
        for (path in jars.split(File.pathSeparator)) ZipFile(path).use { jar ->
            fun read(name: String): String = jar.getInputStream(jar.getEntry(name)
                ?: error("Missing $name in $path")).bufferedReader().use { it.readText() }
            fun expand(source: String): String = Regex("(?m)^#import <([^:]+):([^>]+)>.*$").replace(source) {
                val name = "assets/${it.groupValues[1]}/shaders/${it.groupValues[2]}"
                val text = if (it.groupValues[1] == "sodium") read(name)
                    else javaClass.getResourceAsStream("/$name")!!.bufferedReader().use { r -> r.readText() }
                expand(text)
            }
            val pairs = mutableListOf(Triple(read("assets/sodium/shaders/blocks/block_layer_opaque.vsh"),
                read("assets/sodium/shaders/blocks/block_layer_opaque.fsh"), false))
            if (root != null) {
                val platform = if (path.contains("embeddium")) "forge" else "fabric"
                val blocks = "src/main/resources/assets/valkyrienskies/shaders/blocks"
                pairs += Triple(File(root, "$platform/$blocks/world/block_layer_opaque.vsh").readText(),
                    File(root, "common/$blocks/world/block_layer_opaque.fsh").readText(), false)
                val vertex = File(root, "$platform/$blocks/block_layer_opaque.vsh").readText()
                val fragment = File(root, "common/$blocks/block_layer_opaque.fsh").readText()
                val fadeOut = vertex.indexOf('\n', vertex.indexOf("out "))
                val fadeIn = fragment.indexOf('\n', fragment.lastIndexOf("in "))
                val withFade = vertex.replaceRange(fadeOut, fadeOut, "\nout float v_FadeCoeff;")
                    .replace("void main() {", "void main() {\n    v_FadeCoeff = 1.0;")
                val withSky = fragment.replaceRange(fadeIn, fadeIn,
                    "\nin float v_FadeCoeff;\nuniform sampler2D cfi_sky;")
                    .replace("fragColor = _linearFog", "fragColor = texture(cfi_sky, v_TexCoord) * v_FadeCoeff + _linearFog")
                pairs += Triple(withFade, withSky, true)
            }
            for ((vertex, fragment, ship) in pairs) for (defines in listOf("", "#define USE_FOG\n#define USE_FRAGMENT_DISCARD\n")) {
                fun constants(source: String) = expand(source).replaceFirst("\n", "\n" + defines +
                    "#define USE_VERTEX_COMPRESSION\n#define VERT_POS_SCALE 0.00048828125\n" +
                    "#define VERT_POS_OFFSET -8.0\n#define VERT_TEX_SCALE 0.000030517578125\n")
                val linked = if (ship) {
                    fun shipShader(source: String) = constants(source).replaceFirst("\n", "\n#define VS_SHIP_ON_SHIP\n")
                    program(shipShader(vertex), shipShader(fragment))
                } else {
                    program(FluidOcclusionShader.vertex(constants(vertex), false),
                        FluidOcclusionShader.fragment(constants(fragment)))
                }
                glUseProgram(linked)
                for ((name, unit) in mapOf("u_BlockTex" to 0, "u_LightTex" to 2,
                    "u_VsShipEmitters" to SodiumCompat.SHIP_EMITTER_LIST_TEXTURE_UNIT,
                    "u_VsShipOccluders" to SodiumCompat.SHIP_OCCLUDER_LIST_TEXTURE_UNIT, "cfi_sky" to 13,
                    "u_VsShipShadowMap" to 14, "u_VsShipShadowCompare" to 15)) {
                    glUniform1i(glGetUniformLocation(linked, name), unit)
                }
                if (ship) {
                    assertTrue(glGetUniformLocation(linked, "cfi_sky") >= 0)
                    assertTrue(glGetUniformLocation(linked, "u_VsShipOccluders") >= 0)
                } else {
                    FluidOcclusionRenderer.disableForProgram(linked)
                    assertTrue(FluidOcclusionRenderer.supportsProgram(linked))
                }
                glValidateProgram(linked)
                assertEquals(GL_TRUE, glGetProgrami(linked, GL_VALIDATE_STATUS), glGetProgramInfoLog(linked))
                assertEquals(-1, glGetUniformLocation(linked, "VsFluidOcclusionMask0"))
                FluidOcclusionRenderer.onProgramClosed(linked); glDeleteProgram(linked)
            }
            println("Compiled and validated stock and VS lighting shaders from ${File(path).name}")
        }
    }

    private fun resource(path: String): String = javaClass.getResourceAsStream("/assets/minecraft/shaders/$path")
        ?.bufferedReader()?.use { it.readText() } ?: error("Missing shader resource $path")

    private fun expandImports(source: String): String = Regex("(?m)^#moj_import <([^>]+)>\\s*$")
        .replace(source) {
            expandImports(resource("include/${it.groupValues[1]}"))
                .replace(Regex("(?m)^#version[^\\n]*$"), "")
        }

    private fun program(vertex: String, fragment: String): Int {
        fun compile(type: Int, source: String): Int {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            assertEquals(GL_TRUE, glGetShaderi(shader, GL_COMPILE_STATUS), glGetShaderInfoLog(shader))
            return shader
        }
        val vs = compile(GL_VERTEX_SHADER, vertex)
        val fs = compile(GL_FRAGMENT_SHADER, fragment)
        val program = glCreateProgram()
        glAttachShader(program, vs)
        glAttachShader(program, fs)
        glLinkProgram(program)
        try {
            assertEquals(GL_TRUE, glGetProgrami(program, GL_LINK_STATUS), glGetProgramInfoLog(program))
        } finally {
            glDeleteShader(vs)
            glDeleteShader(fs)
        }
        return program
    }
}
