package org.valkyrienskies.mod.common.util

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.server.level.ServerLevel
import org.joml.Vector3dc
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.vsCore

object DragInfoReporter {
    class Snapshot(size: Int) {
        val drag = Long2ObjectOpenHashMap<Vector3dc>(size)
        val lift = Long2ObjectOpenHashMap<Vector3dc>(size)
    }

    private val empty = Snapshot(0)

    @Volatile
    var snapshot = empty
        private set

    val shipDragValues get() = snapshot.drag
    val shipLiftValues get() = snapshot.lift

    fun tick(level: ServerLevel) {
        // We don't sync this data on servers, so don't bother calculating it
        if (!vsCore.hooks.isPhysicalClient) return

        // We use another class to guard the loading of Minecraft to singleplayer only
        if (!DragInfoReporterClient.isHitboxesEnabled()) {
            snapshot = empty
            return
        }
        if (level !== level.server.overworld()) {
            return
        }
        val ships = level.shipObjectWorld.loadedShips
        val next = Snapshot(ships.size)
        ships.forEach { ship ->
            val controller = ship.dragController ?: return@forEach
            next.drag.put(ship.id, controller.getDragForce())
            next.lift.put(ship.id, controller.getLiftForce())
        }
        snapshot = next
    }
}
