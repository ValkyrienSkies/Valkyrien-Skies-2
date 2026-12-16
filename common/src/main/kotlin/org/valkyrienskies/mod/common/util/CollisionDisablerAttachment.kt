package org.valkyrienskies.mod.common.util

import com.fasterxml.jackson.annotation.JsonIgnore
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.level.ServerLevel
import org.joml.Vector3dc
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.PhysShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.ShipPhysicsListener
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.util.pollUntilEmpty
import org.valkyrienskies.mod.common.assembly.ICopyableAttachment
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

class CollisionDisablerAttachment : ShipPhysicsListener, ICopyableAttachment {
    companion object GroundBodyIdHolder {
        var dimensionToGroundBodyIdImmutable: Map<DimensionId, ShipId> = mapOf()
    }

    private val state = ConcurrentHashMap<ShipId, Boolean>()
    @JsonIgnore
    private var dirty = ConcurrentLinkedQueue<Pair<ShipId, Boolean>>()

    fun set(other: ShipId, disabled: Boolean) {
        val previous = state.put(other, disabled)
        if (previous != disabled) {
            dirty.add(other to disabled)
        }
    }

    fun markDirty() {
        state.forEach { (id, disabled) ->
            dirty.add(id to disabled)
        }
    }

    fun markDirty(id: ShipId) {
        dirty.add(id to state.getOrDefault(id, false))
    }

    @PhysTickOnly
    override fun physTick(
        physShip: PhysShip, physLevel: PhysLevel
    ) {
        dirty.pollUntilEmpty { pair ->
            val other = if (pair.first == -1L) dimensionToGroundBodyIdImmutable[physLevel.dimension] else pair.first
            other?.let {
                if (pair.second) {
                    physLevel.disableCollisionBetween(physShip.id, other)
                } else {
                    physLevel.enableCollisionBetween(physShip.id, other)
                }
            }
        }
    }

    override fun onCopy(
        level: ServerLevel,
        shipOn: LoadedServerShip,
        shipsToBeSaved: List<ServerShip>,
        centerPositions: Map<ShipId, Vector3dc>
    ): CompoundTag {
        val tag = CompoundTag()
        val list = ListTag()

        state.forEach { (shipId, disabled) ->
            val entry = CompoundTag()
            entry.putLong("ShipId", shipId)
            entry.putBoolean("Disabled", disabled)
            list.add(entry)
        }
        tag.put("State", list)

        return tag
    }

    override fun onPaste(
        level: ServerLevel,
        shipOn: LoadedServerShip,
        oldIdToNewShip: Map<Long, ServerShip>,
        centerPositions: Map<Long, Pair<Vector3dc, Vector3dc>>,
        oldJointIdToNewId: Map<Int, Int>,
        tag: CompoundTag
    ) {
        state.clear()
        val list = tag.getList("State", Tag.TAG_COMPOUND.toInt())

        for (i in 0 until list.size) {
            val entry = list.getCompound(i)

            val oldId = entry.getLong("ShipId")
            val disabled = entry.getBoolean("Disabled")

            val newId = oldIdToNewShip[oldId]?.id ?: oldId
            state[newId] = disabled
        }

        markDirty()
    }
}
