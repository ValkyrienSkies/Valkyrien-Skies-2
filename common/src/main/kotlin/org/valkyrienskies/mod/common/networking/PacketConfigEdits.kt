package org.valkyrienskies.mod.common.networking

data class ConfigEditEntry(val file: String, val key: String, val value: String)

data class PacketConfigEdits(val edits: List<ConfigEditEntry>)
