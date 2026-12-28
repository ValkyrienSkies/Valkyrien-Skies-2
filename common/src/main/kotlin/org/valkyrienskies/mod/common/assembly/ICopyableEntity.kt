package org.valkyrienskies.mod.common.assembly;

import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.Item
import org.jetbrains.annotations.ApiStatus
import org.joml.Vector3dc
import org.valkyrienskies.core.api.ships.ServerShip
import java.util.function.Supplier

@ApiStatus.Experimental
interface ICopyableEntity {
    fun onCopy(
        level: ServerLevel,
        tag: CompoundTag,
        shipsBeingCopied: List<ServerShip>,
        centerPositions: Map<Long, Vector3dc>
    ): CompoundTag?

    fun onPaste(
        level: ServerLevel,
        tag: CompoundTag,
        oldShipIdToNewId: Map<Long, Long>,
        centerPositions: Map<Long, Pair<Vector3dc, Vector3dc>>,
        oldJointIdToNewId: Map<Int, Int>
    )

    /**
     * Should return what items are required for pasting in survival. Should be used if cross-ship connection requires additional items. Should be ignored for creative schematics.
     */
    fun pasteSurvivalCost(data: Supplier<CompoundTag>?): Map<Item, Int>? = null
}
