package org.valkyrienskies.mod.common.config

import com.google.gson.JsonParser
import io.mockk.*
import net.minecraft.SharedConstants
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.Bootstrap
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.util.profiling.ProfilerFiller
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.shapes.Shapes
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.valkyrienskies.core.api.physics.blockstates.BoxesBlockShape
import org.valkyrienskies.core.api.physics.blockstates.FluidBoundaryShape
import org.valkyrienskies.core.api.physics.blockstates.LiquidState
import org.valkyrienskies.core.api.physics.blockstates.SolidState
import org.valkyrienskies.core.internal.VsiCore
import org.valkyrienskies.core.internal.physics.blockstates.VsiBlockState
import org.valkyrienskies.core.internal.world.chunks.VsiBlockType
import org.valkyrienskies.mod.common.BlockStateInfo
import org.valkyrienskies.mod.common.DefaultBlockStateInfoProvider
import org.valkyrienskies.mod.common.vsCore
import org.valkyrienskies.mod.mixin.accessors.world.level.block.SlabBlockAccessor
import org.valkyrienskies.mod.mixin.accessors.world.level.block.StairBlockAccessor

class BlockMaterialRegistrationTest {
    companion object {
        @BeforeAll @JvmStatic fun bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() }
    }

    @Test fun `early fallback must not hide registered blue ice dirt and grass materials`() {
        val providers = BlockStateInfo::class.java.getDeclaredField("SORTED_REGISTRY").apply { isAccessible = true }
        val oldProviders = providers.get(BlockStateInfo)
        val registration = MassDatapackResolver::class.java.getDeclaredField("registeredBlocks").apply { isAccessible = true }
        val oldRegistration = registration.getBoolean(MassDatapackResolver)
        val oldProperties = MassDatapackResolver.properties
        @Suppress("UNCHECKED_CAST")
        val savedMaps = listOf("mcBlockStateToVs", "liquidIdToFlowingFluid").map { name ->
            val map = MassDatapackResolver::class.java.getDeclaredField(name).apply { isAccessible = true }
                .get(MassDatapackResolver) as MutableMap<Any?, Any?>
            map to map.toMap()
        }
        val core = mockk<VsiCore>(relaxed = true)
        val shape = mockk<BoxesBlockShape>()
        val fallback = mockk<VsiBlockType>()
        val registered = mutableMapOf<VsiBlockState, VsiBlockType>()
        val boundaries = java.util.IdentityHashMap<SolidState, FluidBoundaryShape?>()
        val fluids = java.util.IdentityHashMap<LiquidState, Pair<String, String>>()
        mockkStatic("org.valkyrienskies.mod.common.VSGameUtilsKt")
        mockkStatic(StairBlockAccessor::class, SlabBlockAccessor::class)
        mockkStatic(MassDatapackResolver::class)
        mockkObject(MassDatapackResolver, recordPrivateCalls = true)
        try {
            every { vsCore } returns core
            every { core.blockTypes.solid } returns fallback
            every { core.blockTypes.getType(any()) } answers { registered[firstArg()] }
            every { StairBlockAccessor.getTopShapes() } returns emptyArray()
            every { StairBlockAccessor.getBottomShapes() } returns emptyArray()
            every { SlabBlockAccessor.getBottomAABB() } returns Shapes.empty()
            every { SlabBlockAccessor.getTopAABB() } returns Shapes.empty()
            every { MassDatapackResolver.generateStairCollisionShapes(any()) } returns emptyMap()
            every { MassDatapackResolver.generateShapeFromVoxel(any()) } returns shape
            every { MassDatapackResolver["runRegisterBlockStateEvent"]() } returns Unit
            val shapeBuilder = mockk<BoxesBlockShape.Builder>(relaxed = true)
            every { core.newSolidStateBoxesShapeBuilder() } returns shapeBuilder
            every { shapeBuilder.addCollisionPoints(any()) } returns shapeBuilder
            every { shapeBuilder.addPositiveBox(any()) } returns shapeBuilder
            every { shapeBuilder.build() } returns shape
            every { core.newLiquidStateBuilder() } answers {
                var key = ""
                var group = ""
                val builder = mockk<LiquidState.Builder>()
                every { builder.materialKey(any()) } answers { key = firstArg(); builder }
                every { builder.mixingGroup(any()) } answers { group = firstArg(); builder }
                every { builder.boxShape(any()) } returns builder
                every { builder.density(any()) } returns builder
                every { builder.dragCoefficient(any()) } returns builder
                every { builder.velocity(any()) } returns builder
                every { builder.build() } answers { mockk<LiquidState>().also { fluids[it] = key to group } }
                builder
            }
            every { core.newSolidStateBuilder() } answers {
                var value = -1.0
                var strength = Double.NaN
                var boundary: FluidBoundaryShape? = null
                val builder = mockk<SolidState.Builder>()
                every { builder.shape(any()) } returns builder
                every { builder.fluidBoundary(any()) } answers { boundary = firstArg(); builder }
                every { builder.elasticity(any()) } returns builder
                every { builder.hardness(any()) } answers { strength = firstArg(); builder }
                every { builder.friction(any()) } answers { value = firstArg(); builder }
                every { builder.build() } answers {
                    val captured = value
                    mockk<SolidState> {
                        every { friction } returns captured
                        every { hardness } returns strength
                    }.also { boundaries[it] = boundary }
                }
                builder
            }
            providers.set(BlockStateInfo, listOf(MassDatapackResolver, DefaultBlockStateInfoProvider))
            BlockStateInfo.invalidateCache()
            val blocks = listOf(Blocks.BLUE_ICE, Blocks.DIRT, Blocks.GRASS_BLOCK).map { it.defaultBlockState() }
            for (state in blocks) assertSame(fallback, BlockStateInfo.get(state)!!.second)

            val resources = listOf("natural/misc", "natural/dirt").associate { name ->
                val path = "/data/valkyrienskies/vs_mass/$name.json"
                ResourceLocation("valkyrienskies", name) to requireNotNull(javaClass.getResourceAsStream(path))
                    .bufferedReader().use { JsonParser.parseReader(it) }
            }.toMutableMap()
            resources[ResourceLocation("test", "boundaries")] = JsonParser.parseString("""[
                {"block":"minecraft:dandelion","fluid_boundary":"closed","priority":999},
                {"block":"minecraft:stone","fluid_boundary":"open","priority":999},
                {"block":"minecraft:water","fluid_mixing_group":"test:aqueous","priority":999},
                {"block":"minecraft:oak_slab","fluid_mixing_group":"test:wrong_solid_group","priority":999}
            ]""")
            val loader = MassDatapackResolver.loader
            val apply = loader.javaClass.getDeclaredMethod("apply", Map::class.java, ResourceManager::class.java, ProfilerFiller::class.java)
                .apply { isAccessible = true }
            apply.invoke(loader, resources, null, null)
            val overrides = listOf(Blocks.DANDELION.defaultBlockState(), Blocks.STONE.defaultBlockState())
            MassDatapackResolver.registerAllBlockStates(blocks + overrides)
            MassDatapackResolver.blockStateData.forEach { registered[it] = mockk() }

            for ((index, state) in blocks.withIndex()) {
                val type = requireNotNull(MassDatapackResolver.getBlockStateType(state))
                val material = registered.entries.single { it.value === type }.key.solidState!!
                assertEquals(listOf(0.0, 0.6, 0.5)[index], material.friction)
                assertSame(type, BlockStateInfo.get(state)!!.second, "Cached material for $state")
            }
            for ((state, expected) in overrides.zip(listOf(FluidBoundaryShape.CLOSED, FluidBoundaryShape.OPEN))) {
                val type = MassDatapackResolver.getBlockStateType(state)
                val material = registered.entries.single { it.value === type }.key.solidState!!
                assertEquals(expected, boundaries[material])
            }
            val wetBlocks = listOf(
                Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true),
                Blocks.WATER.defaultBlockState(),
                Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 4),
                Blocks.LAVA.defaultBlockState()
            )
            for (order in listOf(wetBlocks, wetBlocks.reversed())) {
                MassDatapackResolver.registerAllBlockStates(order)
                MassDatapackResolver.blockStateData.forEach { registered[it] = mockk() }
                for (state in wetBlocks) {
                    val type = MassDatapackResolver.getBlockStateType(state)
                    val material = registered.entries.single { it.value === type }.key.liquidState!!
                    val expected = if (state.block == Blocks.LAVA) "minecraft:lava" to "minecraft:lava"
                        else "minecraft:water" to "test:aqueous"
                    assertEquals(expected, fluids[material], "Material registration for $state")
                }
            }
            val oak = Blocks.OAK_PLANKS.defaultBlockState()
            val bedrock = Blocks.BEDROCK.defaultBlockState()
            val pack = ResourceLocation("test", "oak")
            for ((entry, expected) in listOf(
                """{"block":"minecraft:oak_planks","mass":500}""" to 2.0,
                """{"block":"minecraft:oak_planks","mass":500,"hardness":4}""" to 4.0,
                """{"block":"minecraft:oak_planks","mass":500,"hardness":0}""" to 0.0,
            )) {
                apply.invoke(loader, mutableMapOf(pack to JsonParser.parseString(entry)), null, null)
                MassDatapackResolver.registerAllBlockStates(listOf(oak, bedrock))
                MassDatapackResolver.blockStateData.forEach { registered[it] = mockk() }
                for ((state, hardness) in listOf(oak to expected, bedrock to -1.0)) {
                    val type = MassDatapackResolver.getBlockStateType(state)
                    val solid = registered.entries.single { it.value === type }.key.solidState!!
                    assertEquals(hardness, solid.hardness, "$state with $entry")
                }
            }
        } finally {
            unmockkAll()
            savedMaps.forEach { (map, saved) -> map.clear(); map.putAll(saved) }
            MassDatapackResolver.properties = oldProperties
            registration.setBoolean(MassDatapackResolver, oldRegistration)
            providers.set(BlockStateInfo, oldProviders)
            BlockStateInfo.invalidateCache()
        }
    }
}
