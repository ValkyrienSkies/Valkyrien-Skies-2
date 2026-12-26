package org.valkyrienskies.mod.common.networking

import org.valkyrienskies.core.api.VsCoreApi
import org.valkyrienskies.core.api.codec.VsCodec
import org.valkyrienskies.core.api.codec.VsReader
import org.valkyrienskies.core.api.codec.VsWriter
import org.valkyrienskies.mod.common.distant.DistantShipSnapshots

data class PacketShipRenderDistance(
    val viewDistance: Int,
    val renderDistantShips: Boolean,
    val dimension: String,
)

data class PacketDistantShip(
    val shipId: Long,
    val dimension: String,
    val revision: Int,
    val shipAABB: IntArray,
    val transform: DoubleArray,
    val transformIntervalTicks: Int,
    val snapshot: ByteArray,
    val remainingParts: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PacketDistantShip) return false
        return shipId == other.shipId && dimension == other.dimension && revision == other.revision &&
            shipAABB.contentEquals(other.shipAABB) && transform.contentEquals(other.transform) &&
            transformIntervalTicks == other.transformIntervalTicks && snapshot.contentEquals(other.snapshot) &&
            remainingParts == other.remainingParts
    }

    override fun hashCode(): Int {
        var result = shipId.hashCode()
        result = 31 * result + dimension.hashCode()
        result = 31 * result + revision
        result = 31 * result + shipAABB.contentHashCode()
        result = 31 * result + transform.contentHashCode()
        result = 31 * result + transformIntervalTicks
        result = 31 * result + snapshot.contentHashCode()
        result = 31 * result + remainingParts
        return result
    }
}

data class PacketDistantShipSections(
    val shipId: Long,
    val dimension: String,
    val baseRevision: Int,
    val revision: Int,
    val shipAABB: IntArray,
    val sections: ByteArray,
    val removedSections: LongArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PacketDistantShipSections) return false
        return shipId == other.shipId && dimension == other.dimension && baseRevision == other.baseRevision &&
            revision == other.revision && shipAABB.contentEquals(other.shipAABB) &&
            sections.contentEquals(other.sections) && removedSections.contentEquals(other.removedSections)
    }

    override fun hashCode(): Int {
        var result = shipId.hashCode()
        result = 31 * result + dimension.hashCode()
        result = 31 * result + baseRevision
        result = 31 * result + revision
        result = 31 * result + shipAABB.contentHashCode()
        result = 31 * result + sections.contentHashCode()
        result = 31 * result + removedSections.contentHashCode()
        return result
    }
}

/** Server to client: new transforms of moving distant ships. [transforms] holds [DistantShipTransforms.SIZE] values per ship. */
data class PacketDistantShipTransforms(
    val dimension: String,
    val intervalTicks: Int,
    val shipIds: LongArray,
    val transforms: DoubleArray,
) {
    init {
        require(transforms.size == shipIds.size * DistantShipTransforms.SIZE) {
            "Expected ${shipIds.size * DistantShipTransforms.SIZE} transform values for ${shipIds.size} ships, got ${transforms.size}"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PacketDistantShipTransforms) return false
        return dimension == other.dimension && intervalTicks == other.intervalTicks &&
            shipIds.contentEquals(other.shipIds) && transforms.contentEquals(other.transforms)
    }

    override fun hashCode(): Int =
        31 * (31 * (31 * dimension.hashCode() + intervalTicks) + shipIds.contentHashCode()) +
            transforms.contentHashCode()
}

/** Server to client: stop drawing these distant ships. */
data class PacketRemoveDistantShips(val shipIds: LongArray) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PacketRemoveDistantShips) return false
        return shipIds.contentEquals(other.shipIds)
    }

    override fun hashCode(): Int = shipIds.contentHashCode()
}

/**
 * Layout of a ship transform in distant ship packets: position in the world (3), rotation quaternion x, y, z, w (4),
 * scaling (3), and position in the shipyard (3).
 */
object DistantShipTransforms {
    const val SIZE = 13
    const val POSITION = 0
    const val ROTATION = 3
    const val SCALING = 7
    const val POSITION_IN_MODEL = 10
}

/** Codecs of the distant ship messages, registered in [VsMessages]. */
internal class DistantShipCodecs(vsApi: VsCoreApi) {
    private val dimensionCodec = vsApi.newStringCodec(256)

    private val snapshotCodec = vsApi.newByteArrayCodec(DistantShipSnapshots.MAX_PAYLOAD_BYTES)

    private val shipIds = vsApi.newVarLongArrayCodec(MAX_SHIPS)

    private val sectionKeys: VsCodec<LongArray> = vsApi.newCodec(
        { w, v ->
            w.writeVarInt(v.size)
            for (k in v) w.writeLong(k)
        },
        { r -> LongArray(r.readLength(MAX_SECTIONS, 8)) { r.readLong() } },
    )

    private val transforms: VsCodec<DoubleArray> = vsApi.newCodec(
        { w, v ->
            w.writeVarInt(v.size)
            for (d in v) w.writeDouble(d)
        },
        { r -> DoubleArray(r.readLength(MAX_SHIPS * DistantShipTransforms.SIZE, 8)) { r.readDouble() } },
    )

    val SHIP_RENDER_DISTANCE: VsCodec<PacketShipRenderDistance> = vsApi.newCompositeCodec(
        vsApi.varIntCodec, PacketShipRenderDistance::viewDistance,
        vsApi.booleanCodec, PacketShipRenderDistance::renderDistantShips,
        dimensionCodec, PacketShipRenderDistance::dimension,
        ::PacketShipRenderDistance
    )

    val DISTANT_SHIP: VsCodec<PacketDistantShip> = object : VsCodec<PacketDistantShip> {
        override fun encode(writer: VsWriter, value: PacketDistantShip) = with(value) {
            require(shipAABB.size == 6) { "Ship AABB has ${shipAABB.size} values, expected 6" }
            require(transform.size == DistantShipTransforms.SIZE) {
                "Transform has ${transform.size} values, expected ${DistantShipTransforms.SIZE}"
            }
            writer.writeVarLong(shipId)
            dimensionCodec.encode(writer, value.dimension)
            writer.writeVarInt(revision)
            for (v in shipAABB) writer.writeZigZagInt(v)
            for (v in transform) writer.writeDouble(v)
            writer.writeVarInt(transformIntervalTicks)
            snapshotCodec.encode(writer, value.snapshot)
            writer.writeVarInt(remainingParts)
        }

        override fun decode(reader: VsReader): PacketDistantShip {
            val shipId = reader.readVarLong()
            val dimension = dimensionCodec.decode(reader)
            val revision = reader.readVarInt()
            val shipAABB = IntArray(6) { reader.readZigZagInt() }
            val transform = DoubleArray(DistantShipTransforms.SIZE) { reader.readDouble() }
            val transformIntervalTicks = reader.readVarInt()
            val snapshot = snapshotCodec.decode(reader)
            val remainingParts = reader.readVarInt()
            require(remainingParts >= 0) { "Negative remainingParts: $remainingParts" }
            return PacketDistantShip(
                shipId = shipId,
                dimension = dimension,
                revision = revision,
                shipAABB = shipAABB,
                transform = transform,
                transformIntervalTicks = transformIntervalTicks,
                snapshot = snapshot,
                remainingParts = remainingParts,
            )
        }
    }

    val DISTANT_SHIP_SECTIONS: VsCodec<PacketDistantShipSections> = object : VsCodec<PacketDistantShipSections> {
        override fun encode(writer: VsWriter, value: PacketDistantShipSections) = with(value) {
            require(shipAABB.size == 6) { "Ship AABB has ${shipAABB.size} values, expected 6" }
            writer.writeVarLong(shipId)
            dimensionCodec.encode(writer, value.dimension)
            writer.writeVarInt(baseRevision)
            writer.writeVarInt(revision)
            for (v in shipAABB) writer.writeZigZagInt(v)
            snapshotCodec.encode(writer, value.sections)
            sectionKeys.encode(writer, value.removedSections)
        }

        override fun decode(reader: VsReader) = PacketDistantShipSections(
            shipId = reader.readVarLong(),
            dimension = dimensionCodec.decode(reader),
            baseRevision = reader.readVarInt(),
            revision = reader.readVarInt(),
            shipAABB = IntArray(6) { reader.readZigZagInt() },
            sections = snapshotCodec.decode(reader),
            removedSections = sectionKeys.decode(reader),
        )
    }

    val DISTANT_SHIP_TRANSFORMS: VsCodec<PacketDistantShipTransforms> = vsApi.newCompositeCodec(
        dimensionCodec, PacketDistantShipTransforms::dimension,
        vsApi.varIntCodec, PacketDistantShipTransforms::intervalTicks,
        shipIds, PacketDistantShipTransforms::shipIds,
        transforms, PacketDistantShipTransforms::transforms,
        ::PacketDistantShipTransforms
    )

    val REMOVE_DISTANT_SHIPS: VsCodec<PacketRemoveDistantShips> =
        vsApi.newCompositeCodec(shipIds, PacketRemoveDistantShips::shipIds, ::PacketRemoveDistantShips)

    private companion object {
        const val MAX_SHIPS = 1 shl 20
        const val MAX_SECTIONS = 1 shl 20
    }
}
