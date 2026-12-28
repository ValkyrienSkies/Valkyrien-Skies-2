package org.valkyrienskies.mod.common.schematic

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import org.jetbrains.annotations.ApiStatus
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.mod.common.assembly.ICopyableBlock

/**
 * Lets an addon take part in [VdexWrapper.saveShip] and [VdexWrapper.loadShip].
 *
 * Register with [VdexExtensions.register].
 */
@ApiStatus.Experimental
interface VdexExtension {
    /**
     * Returns ids of ships that should be saved alongside [shipId]. Called for every ship found while collecting,
     * so connections are followed transitively together with VS joints.
     */
    fun collectConnectedShips(level: ServerLevel, shipId: Long): Collection<Long> = emptyList()

    /**
     * Returns ids of serialized joints to leave out of the file, for joints the extension recreates itself.
     * Called once per save.
     */
    fun excludedJoints(level: ServerLevel): Set<Int> = emptySet()

    /**
     * Called for each saved ship after its structure template has been written, before it is stored in the file.
     * [VdexTemplateContext.template] may be modified in place.
     */
    fun editTemplate(level: ServerLevel, context: VdexTemplateContext) {}

    /**
     * Returns a payload to store in the file for this extension, or null to store nothing.
     * Storing a payload marks the extension's mod as required in the mod list.
     */
    fun save(level: ServerLevel, context: VdexSaveContext): CompoundTag? = null

    /**
     * Called once per paste, after every ship has loaded, joints have been added and [ICopyableBlock]s have been processed.
     * Called whether or not the file contains a payload for this extension.
     */
    fun onPasted(level: ServerLevel, context: VdexPasteContext) {}
}

/**
 * @property origin The shipyard position that the template's (0, 0, 0) corresponds to.
 */
data class VdexTemplateContext(
    val ship: ServerShip,
    val nbtFile: String,
    val origin: BlockPos,
    val template: CompoundTag,
    val shipsBeingSaved: List<ServerShip>,
)

/**
 * @property origins Template origins in the source shipyard, keyed by ship id.
 */
data class VdexSaveContext(
    val ships: List<ServerShip>,
    val metadata: VdexMetadata,
    val origins: Map<Long, BlockPos>,
)

/**
 * @property payload The payload this extension stored when the file was saved, if any.
 * @property oldIdToNewShip New ships keyed by the ship id stored in the file.
 * @property origins Template origins in the new shipyard, keyed by the ship id stored in the file.
 * @property oldJointIdToNewId New ids of joints stored in the file and recreated by VDex.
 */
data class VdexPasteContext(
    val data: VdexData,
    val payload: CompoundTag?,
    val oldIdToNewShip: Map<Long, ServerShip>,
    val origins: Map<Long, BlockPos>,
    val oldJointIdToNewId: Map<Int, Int>,
)

object VdexExtensions {
    private val extensions = LinkedHashMap<String, VdexExtension>()

    @JvmStatic
    @Synchronized
    fun register(modId: String, extension: VdexExtension) {
        require(modId.isNotBlank() && modId.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }) { "Invalid mod id $modId" }
        require(extensions.putIfAbsent(modId, extension) == null) { "A VDex extension is already registered for $modId" }
    }

    @JvmStatic
    fun payloadFile(modId: String) = "extensions/$modId.nbt"

    @Synchronized
    internal fun all(): Map<String, VdexExtension> = LinkedHashMap(extensions)
}
