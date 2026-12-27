package org.valkyrienskies.mod.common.config

import com.google.gson.JsonParser
import net.minecraft.SharedConstants
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.state.properties.SlabType
import net.minecraft.world.level.material.Fluids
import org.joml.primitives.AABBi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.client.ClientBlockInfo
import org.valkyrienskies.mod.client.ClientBlockStateInfo
import org.valkyrienskies.mod.client.stateInfoKey

class PhysicsPropertiesTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun setup() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private fun load(rows: String) = PhysicsProperties.load(
        mapOf(ResourceLocation("test:mass") to JsonParser.parseString("[$rows]"))
    )

    @Test
    fun stateChangesOnlyMatchingPropertiesAndKeepsBlockDefaults() {
        val rules = load("""
            {"block":"minecraft:oak_slab","mass":50,"friction":0.3,
             "states":{"type=double":{"mass":100},"waterlogged=true,type=top":{"friction":0.2}}},
            {"block":"minecraft:oak_slab[type=bottom,waterlogged=false]","hardness":7}
        """)
        val bottom = Blocks.OAK_SLAB.defaultBlockState()
        val top = bottom.setValue(SlabBlock.TYPE, SlabType.TOP)
        val double = bottom.setValue(SlabBlock.TYPE, SlabType.DOUBLE)
        assertEquals(50.0, rules[bottom]?.mass)
        assertEquals(7.0, rules[bottom]?.hardness)
        assertNull(rules[top]?.hardness)
        assertEquals(100.0, rules[double]?.mass)
        assertEquals(0.3, rules[double]?.friction)
        assertEquals(0.3, rules[top]?.friction)
        assertEquals(0.2, rules[top.setValue(SlabBlock.WATERLOGGED, true)]?.friction)
    }

    @Test
    fun priorityPrecedesSpecificityAndStateOnlyRulesDoNotClaimOtherStates() {
        val rules = load("""
            {"block":"minecraft:oak_slab","states":{"type=double":{"mass":125}}},
            {"block":"minecraft:stone_slab[type=double]","mass":125},
            {"block":"minecraft:stone_slab","priority":500,"mass":87},
            {"block":"minecraft:oak_slab[type=impossible]","mass":1000}
        """)
        assertNull(rules[Blocks.OAK_SLAB.defaultBlockState()])
        assertEquals(125.0, rules[Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE)]?.mass)
        assertEquals(87.0, rules[Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE)]?.mass)
    }

    @Test
    fun fluidsUseTheSourceAsFallbackButCanOverrideFlowingStates() {
        val rules = load("""
            {"fluid":"minecraft:water","density":850,"drag":0.5},
            {"fluid":"minecraft:flowing_water","states":{"level=4":{"drag_coefficient":0.125}}},
            {"fluid":"minecraft:lava","density":2750,"fluid_mixing_group":"test:molten"}
        """)
        val still = Fluids.WATER.defaultFluidState()
        val flowing = Fluids.FLOWING_WATER.getFlowing(4, false)
        assertEquals(FluidPhysics(850.0, 0.5), rules[still])
        assertEquals(FluidPhysics(850.0, 0.125), rules[flowing])
        assertEquals(FluidPhysics(850.0, 0.5), rules[Fluids.FLOWING_WATER.getFlowing(3, true)])
        assertEquals("test:molten", rules[Fluids.LAVA.defaultFluidState()]?.mixingGroup)
    }

    @Test
    fun onePixelAndCompoundShapesUseInclusiveSixteenthBlockCoordinates() {
        val rules = load("""
            {"block":"minecraft:gold_block","shape":[1,5,9,1,5,9]},
            {"block":"minecraft:stone","shape":[[0,0,0,15,5,15],[1,6,1,14,13,14]]},
            {"block":"minecraft:dirt","shape":"empty"}
        """)
        assertEquals(AABBi(1, 5, 9, 1, 5, 9), rules[Blocks.GOLD_BLOCK.defaultBlockState()]?.shape?.single())
        assertEquals(2, rules[Blocks.STONE.defaultBlockState()]?.shape?.size)
        assertTrue(rules[Blocks.DIRT.defaultBlockState()]!!.shape!!.isEmpty())
    }

    @Test
    fun invalidEntriesLeaveOtherRulesUsable() {
        val rules = load("""
            {"block":"minecraft:stone","shape":[0,0,0,16,16,16]},
            {"block":"minecraft:sand","shape":[4,1,2,1,3,4]},
            {"block":"minecraft:dirt","shape":[0,0.5,0,1,1,1]},
            {"fluid":"minecraft:water","drag":-1},
            {"block":"minecraft:copper_block","mass":1e999},
            {"block":"minecraft:gold_block","mass":16}
        """)
        for (block in listOf(Blocks.STONE, Blocks.SAND, Blocks.DIRT, Blocks.COPPER_BLOCK))
            assertNull(rules[block.defaultBlockState()])
        assertNull(rules[Fluids.WATER.defaultFluidState()])
        assertEquals(16.0, rules[Blocks.GOLD_BLOCK.defaultBlockState()]?.mass)
    }

    @Test
    fun clientKeepsBaseEntryForLegacyConsumersAndDropsStaleStateOverrides() {
        val block = Blocks.OAK_SLAB
        val id = BuiltInRegistries.BLOCK.getKey(block)
        val single = block.defaultBlockState()
        val double = single.setValue(SlabBlock.TYPE, SlabType.DOUBLE)
        val base = ClientBlockInfo(25.0, 0.2, 0.1)
        val extra = base.copy(mass = 50.0)
        try {
            ClientBlockStateInfo.registerBlockInfo(id, base)
            ClientBlockStateInfo.registerBlockInfo(stateInfoKey(double, id), extra)
            assertEquals(base, ClientBlockStateInfo.getBlockInfo(id))
            assertEquals(base, ClientBlockStateInfo.getBlockInfo(single))
            assertEquals(extra, ClientBlockStateInfo.getBlockInfo(double))
            ClientBlockStateInfo.disable()
            assertNull(ClientBlockStateInfo.getBlockInfo(double))
        } finally {
            ClientBlockStateInfo.disable()
        }
    }
}
