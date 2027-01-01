package org.valkyrienskies.mod.common.networking

data class ConfigEditEntry(val file: String, val key: String, val value: String)

data class PacketConfigEdits(val edits: List<ConfigEditEntry>)

data class PacketConfigEditResult(val applied: List<ConfigEditEntry>, val rejected: Int)
