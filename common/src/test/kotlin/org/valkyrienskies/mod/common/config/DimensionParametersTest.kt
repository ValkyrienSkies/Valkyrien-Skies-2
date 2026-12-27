package org.valkyrienskies.mod.common.config

import com.google.gson.JsonParser
import io.mockk.mockk
import io.mockk.verify
import net.minecraft.resources.ResourceLocation
import org.joml.Vector3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.internal.world.VsiServerShipWorld

class DimensionParametersTest {
    private val id = "minecraft:dimension:minecraft:overworld"

    private fun resolve(rows: String) = DimensionParametersResolver.resolve(
        mapOf(ResourceLocation("test:defaults") to JsonParser.parseString("[$rows]"))
    ).getValue(id)

    @Test
    fun higherPriorityEntriesOverrideOnlyTheirOwnFields() {
        val params = resolve("""
            {"dimensionId":"minecraft:overworld","gravity":[1,-5,3],"airResistance":0.25,"priority":2},
            {"dimensionId":"$id","maxYPos":2000,"seaLevel":62,"gravity":[0,-10,0],"priority":-1},
            {"dimensionId":"$id","gravity":[0,-2,0]}
        """)
        assertEquals(2000.0, params.maxY)
        assertEquals(62.0, params.seaLevel)
        assertEquals(Vector3d(1.0, -5.0, 3.0), params.gravity)
        assertEquals(0.25, params.airResistance)
    }

    @Test
    fun invalidEntriesCannotPoisonTheAtmosphere() {
        val params = resolve("""
            {"dimensionId":"$id","seaLevel":20,"maxYPos":400,"priority":-1},
            {"dimensionId":"$id","seaLevel":800},
            {"dimensionId":"$id","gravity":[0,1e999,0]},
            {"dimensionId":"$id","gravity":[2,-1]},
            {"dimensionId":"$id","airResistance":-1}
        """)
        assertEquals(400.0, params.maxY)
        assertEquals(20.0, params.seaLevel)
        assertEquals(Vector3d(0.0, -10.0, 0.0), params.gravity)
        assertEquals(1.0, params.airResistance)
    }

    @Test
    fun resistanceOnlyEditsAndRemovalReachTheLoadedWorld() {
        val world = mockk<VsiServerShipWorld>(relaxed = true)
        val normal = resolve("""{"dimensionId":"$id"}""")
        val edited = resolve("""{"dimensionId":"$id","airResistance":0}""")
        DimensionParametersResolver.reloadDimension(world, id, normal, edited)
        DimensionParametersResolver.reloadDimension(world, id, edited, null)
        DimensionParametersResolver.reloadDimension(world, id, null, null)
        verify(exactly = 1) { world.updateAirResistance(id, 0.0) }
        verify(exactly = 1) { world.updateAirResistance(id, 1.0) }
    }
}
