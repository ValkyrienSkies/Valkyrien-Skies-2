package org.valkyrienskies.mod.client

import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.block.state.BlockState
import org.jetbrains.annotations.ApiStatus

data class ClientBlockInfo(
    val mass: Double,
    val friction: Double,
    val elasticity: Double,
)

private const val STATE_PREFIX = "block_state/"

internal fun stateInfoKey(state: BlockState, id: ResourceLocation): ResourceLocation {
    val index = state.block.stateDefinition.possibleStates.indexOf(state)
    return ResourceLocation("valkyrienskies", "$STATE_PREFIX${id.namespace}/${id.path}/$index")
}

/**
 * For getting block mass, friction, and elasticity on the client side
 */
object ClientBlockStateInfo {
    private val idToBlockData: MutableMap<ResourceLocation, ClientBlockInfo> = HashMap()
    private val states = hashMapOf<BlockState, ClientBlockInfo>()

    /**
     * True if mass gets synced to client.
     * Only serves to disable mass tooltip and jei search when mass doesn't get synced to prevent confusion
     */
    var clientHasMassInfo = false

    /**
     * Used to register clientside block data. For internal use only.
     */
    @ApiStatus.Internal
    fun registerBlockInfo(id: ResourceLocation, clientBlockInfo: ClientBlockInfo) {
        if (id.namespace == "valkyrienskies" && id.path.startsWith(STATE_PREFIX)) {
            val key = id.path.removePrefix(STATE_PREFIX)
            val index = key.substringAfterLast('/').toIntOrNull() ?: return
            val blockId = ResourceLocation.tryParse(key.substringBeforeLast('/').replaceFirst('/', ':')) ?: return
            val block = BuiltInRegistries.BLOCK.getOptional(blockId).orElse(null) ?: return
            val state = block.stateDefinition.possibleStates.getOrNull(index) ?: return
            states[state] = clientBlockInfo
            return
        }
        idToBlockData[id] = clientBlockInfo
    }

    fun getBlockInfo(blockState: BlockState): ClientBlockInfo? =
        states[blockState] ?: idToBlockData[BuiltInRegistries.BLOCK.getKey(blockState.block)]

    fun getBlockInfo(id: ResourceLocation): ClientBlockInfo? = idToBlockData[id]

    /**
     * Clears data and disables mass tooltip
     */
    @ApiStatus.Internal
    fun disable() {
        clientHasMassInfo = false
        idToBlockData.clear()
        states.clear()
    }
}
