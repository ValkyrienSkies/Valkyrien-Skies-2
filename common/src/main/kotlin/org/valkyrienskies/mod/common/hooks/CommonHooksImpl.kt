package org.valkyrienskies.mod.common.hooks

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.Level
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.ServerShipWorld
import org.valkyrienskies.core.api.world.ShipWorld
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.internal.hooks.VsiCoreHooksOut
import org.valkyrienskies.core.internal.hooks.VsiPlayState
import org.valkyrienskies.core.internal.hooks.VsiPlayState.CLIENT_MULTIPLAYER
import org.valkyrienskies.core.internal.hooks.VsiPlayState.CLIENT_SINGLEPLAYER
import org.valkyrienskies.core.internal.hooks.VsiPlayState.CLIENT_TITLESCREEN
import org.valkyrienskies.core.internal.hooks.VsiPlayState.SERVERSIDE
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.config.MassDatapackResolver
import org.valkyrienskies.mod.common.config.SlugDatapackResolver
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.getLevelFromDimensionId
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.vsCore

abstract class CommonHooksImpl : VsiCoreHooksOut {

    override var enableBlockEdgeConnectivity: Boolean
        get() = vsCore.hooks.enableBlockEdgeConnectivity
        set(value) {}

    override var enableBlockCornerConnectivity: Boolean
        get() = vsCore.hooks.enableBlockCornerConnectivity
        set(value) {}

    override var enableConnectivity: Boolean
        get() = vsCore.hooks.enableConnectivity
        set(value) {}

    override var enableWorldConnectivity: Boolean
        get() = vsCore.hooks.enableWorldConnectivity
        set(value) {}

    override var enableSplitting: Boolean
        get() = vsCore.hooks.enableSplitting
        set(value) {}

    override var enableDrag: Boolean
        get() = vsCore.hooks.enableDrag
        set(value) {}

    override var enableLift: Boolean
        get() = vsCore.hooks.enableLift
        set(value) {}

    override var dragCoefficient: Double
        get() = vsCore.hooks.dragCoefficient
        set(value) {}

    override var dragMultiplier: Double
        get() = vsCore.hooks.dragMultiplier
        set(value) {}

    override var liftMultiplier: Double
        get() = vsCore.hooks.liftMultiplier
        set(value) {}

    override val playState: VsiPlayState
        get() {
            if (!isPhysicalClient) {
                return SERVERSIDE
            }

            // Client is not connected to any game
            if (Minecraft.getInstance().connection?.connection?.isConnected != true) {
                return CLIENT_TITLESCREEN
            }

            // Client is in Singleplayer (or has their singleplayer world open to LAN)
            if (Minecraft.getInstance().singleplayerServer != null) {
                return CLIENT_SINGLEPLAYER
            }

            return CLIENT_MULTIPLAYER
        }

    @PhysTickOnly
    override fun onFrozenPhysicsTick(level: PhysLevel) {
        ValkyrienSkiesMod.onFrozenPhysicsTick(level)
    }

    override fun isShipAirBlock(world: ShipWorld, dimensionId: DimensionId, x: Int, y: Int, z: Int): Boolean? {
        if (world !is ServerShipWorld) {
            return if (isPhysicalClient) ClientAir.query(world, dimensionId, x, y, z) else null
        }
        val server = ValkyrienSkiesMod.currentServer ?: return null
        if (!server.isSameThread || server.shipObjectWorld !== world) return null
        val level = server.getLevelFromDimensionId(dimensionId) ?: return null
        return level.airCell(x, y, z, useRegisteredShape = true)
    }

    private object ClientAir {
        fun query(world: ShipWorld, dimensionId: DimensionId, x: Int, y: Int, z: Int): Boolean? {
            val client = Minecraft.getInstance()
            if (!client.isSameThread || client.shipObjectWorld !== world) return null
            val level = client.level?.takeIf { it.dimensionId == dimensionId } ?: return null
            return level.airCell(x, y, z, useRegisteredShape = client.singleplayerServer != null)
        }
    }

    override fun generateSlug(): String {
        return SlugDatapackResolver.generateSlug()
    }

    override val currentShipServerWorld: ShipWorld?
        get() = ValkyrienSkiesMod.currentServer?.shipObjectWorld

    override val currentShipClientWorld: ShipWorld
        get() = Minecraft.getInstance().shipObjectWorld!!
}

private fun Level.airCell(x: Int, y: Int, z: Int, useRegisteredShape: Boolean): Boolean? {
    val chunk = chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
    val state = chunk.getBlockState(BlockPos(x, y, z))
    if (state.isAir) return true
    if (useRegisteredShape) return MassDatapackResolver.shipAirCell(state)
    if (state.block.hasDynamicShape()) return null
    return if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) false else null
}
