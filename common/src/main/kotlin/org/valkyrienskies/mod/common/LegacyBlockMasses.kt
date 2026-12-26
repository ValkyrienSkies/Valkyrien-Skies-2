package org.valkyrienskies.mod.common

import com.google.gson.Gson
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import org.joml.Vector3ic
import kotlin.math.abs

internal object LegacyBlockMasses {
    private data class Entry(val v240: Double, val v242: Double, val v246: Double, val blocks: List<String>)

    private val defaults = doubleArrayOf(100.0, 100.0, 100.0)
    private val masses = buildMap {
        val file = requireNotNull(LegacyBlockMasses::class.java.getResourceAsStream("/valkyrienskies/legacy_block_masses.json"))
        val entries = file.bufferedReader().use { Gson().fromJson(it, Array<Entry>::class.java) }
        for (entry in entries) {
            val values = doubleArrayOf(entry.v240, entry.v242, entry.v246)
            for (id in entry.blocks) put(id, values)
        }
    }

    private fun weights(state: BlockState): DoubleArray {
        masses[BuiltInRegistries.BLOCK.getKey(state.block).toString()]?.let { return it }
        for (tag in state.tags.iterator()) {
            masses["#${tag.location()}"]?.let { return it }
        }
        return defaults
    }

    fun recover(blocks: Map<Vector3ic, BlockState>, savedMass: Double, supply: (Map<Vector3ic, Double>) -> Boolean) {
        if (!savedMass.isFinite() || savedMass <= 0) return
        val cache = HashMap<Block, DoubleArray>()
        val totals = DoubleArray(defaults.size)
        for (state in blocks.values) {
            val weights = cache.getOrPut(state.block) { weights(state) }
            for (i in totals.indices) totals[i] += weights[i]
        }
        for (i in totals.indices) {
            if (abs(totals[i] - savedMass) > savedMass * 1e-9) continue
            if ((0 until i).any { prev -> cache.values.all { it[prev] == it[i] } }) continue
            if (supply(blocks.mapValues { cache.getValue(it.value.block)[i] })) return
        }
    }
}
