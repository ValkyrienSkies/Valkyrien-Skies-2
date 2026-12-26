package org.valkyrienskies.mod.common.util

import com.fasterxml.jackson.annotation.JsonIgnore
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.level.ServerLevel
import org.joml.Vector3dc
import org.valkyrienskies.core.api.bodies.PhysVsBody
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.core.api.ships.PhysShip
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.ships.properties.ShipId
import org.valkyrienskies.core.api.util.PhysTickOnly
import org.valkyrienskies.core.api.world.PhysLevel
import org.valkyrienskies.core.api.world.properties.DimensionId
import org.valkyrienskies.core.internal.hooks.VsiFrozenShipListener
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.mod.common.assembly.ICopyableAttachment
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

class CollisionDisablerAttachment : VsiFrozenShipListener, ICopyableAttachment {
    companion object GroundBodyIdHolder {
        var dimensionToGroundBodyIdImmutable: Map<DimensionId, ShipId> = mapOf()

        internal fun setPair(ship: VsiServerShip, other: VsiServerShip?, disabled: Boolean) {
            if (ship.id == other?.id) return
            val id = other?.id ?: -1L
            val type = CollisionDisablerAttachment::class.java
            val saved = ship.getAttachmentBeforeLoad(type)
            val reverse = other?.getAttachmentBeforeLoad(type)
            if (reverse != null && reverse.state.containsKey(ship.id)) {
                if (saved?.state?.containsKey(id) != true) {
                    reverse.set(ship.id, disabled)
                    return
                }
                reverse.state.remove(ship.id)
                reverse.applied.remove(ship.id)
            }
            val owner = saved ?: CollisionDisablerAttachment().also {
                if (ship is LoadedServerShip) ship.setAttachment(it) else ship.setAttachmentBeforeLoad(it)
            }
            owner.set(id, disabled)
        }
    }

    private val state = ConcurrentHashMap<ShipId, Boolean>()
    @JsonIgnore
    private val applied = ConcurrentHashMap<ShipId, AppliedPair>()

    private class AppliedPair(ship: PhysShip, body: PhysVsBody, val disabled: Boolean) {
        val owner = WeakReference(ship)
        val other = WeakReference(body)
    }

    fun set(other: ShipId, disabled: Boolean) {
        state[other] = disabled
        applied.remove(other)
    }

    fun markDirty() {
        applied.clear()
    }

    fun markDirty(id: ShipId) {
        state.putIfAbsent(id, false)
        applied.remove(id)
    }

    @PhysTickOnly
    override fun physTick(physShip: PhysShip, physLevel: PhysLevel) {
        state.forEach { (id, disabled) ->
            val other = id.takeUnless { it == -1L }
            val body = (other ?: physLevel.groundBodyId)?.let(physLevel::getBodyById)
            if (body == null || other == physShip.id) {
                applied.remove(id)
                return@forEach
            }
            val pair = applied[id]
            if (pair?.disabled == disabled && pair.owner.refersTo(physShip) && pair.other.refersTo(body)) {
                return@forEach
            }
            if (disabled) {
                physLevel.disableCollisionBetween(physShip.id, other)
            } else {
                physLevel.enableCollisionBetween(physShip.id, other)
            }
            applied[id] = AppliedPair(physShip, body, disabled)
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
