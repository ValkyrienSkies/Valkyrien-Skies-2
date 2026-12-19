package org.valkyrienskies.mod.common.command

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.BooleanNode
import com.fasterxml.jackson.databind.node.FloatNode
import com.fasterxml.jackson.databind.node.MissingNode
import com.fasterxml.jackson.databind.node.NullNode
import com.fasterxml.jackson.databind.node.NumericNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.node.ShortNode
import com.mojang.serialization.JsonOps
import net.minecraft.nbt.ByteTag
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.DoubleTag
import net.minecraft.nbt.FloatTag
import net.minecraft.nbt.IntTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.LongTag
import net.minecraft.nbt.ShortTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag

/**
 * NBT (at least on 1.20.1) cannot be trusted IN THE SLIGHTEST with type information.
 *
 * Originally we had jackson -> json -> GSON -> nbt, but it turns out the
 * official:tm: mojang util [JsonOps] converts numbers into
 * different types depending on their size. Which would be fine... if it was at all consistent!!
 *
 * If you write an untyped number into a command (e.g. `5.5` instead of `5.5d`),
 * instead of going through the same auto-type system its just
 * ALWAYS A FLOAT (if it has decimals, otherwise it's always an int)!
 *
 * why.
 *
 * So if we wanted to fix this, e.g. make everything always a double for consistency regardless
 * of number size, we would have to copy the entirety of [JsonOps] just to tweak [JsonOps.getNumberValue]
 *
 * So instead, we might aswell copy out the whole translation util but skip out GSON entirely.
 * Straight from jackson -> nbt. That way we can also retain original type data, so its consistent per variable
 * regardless of everything else.
 */
object JacksonNbtUtil {
    fun convertToTag(node: JsonNode): Tag {
        if (node.isObject) {
            val tag = CompoundTag()
            for ((key, value) in node.fields()) {
                tag.put(key, convertToTag(value))
            }
            return tag
        }

        if (node.isArray) {
            val tag = ListTag()
            for (value in node) {
                val tempTag = CompoundTag()
                // We have to store as "": value because nbt lists can't hold values of different types.
                // Although java lists are usually single types, they aren't when there's null involved.
                // E.g. [1, 2, null] -> [1, 2, {}] -> error
                // So it becomes instead [{"": 1}, {"": 2}, {"": {}}]
                tempTag.put("", convertToTag(value))
                tag.add(tempTag)
            }
            return tag
        }

        if (node.isBoolean) {
            return ByteTag.valueOf(node.asBoolean())
        }

        if (node.isBinary) {
            val bytes = node.binaryValue().map { b -> ByteTag.valueOf(b) }
            val list = ListTag()
            list.addAll(bytes)
            return list
        }

        if (node is NumericNode) {
            return convertToNumberTag(node)
        }

        if (node.isTextual) {
            return StringTag.valueOf(node.textValue())
        }

        // Should only be MissingNode and NullNode left
        return CompoundTag() // {} because nbt has no null
    }

    fun convertToNumberTag(node: NumericNode): Tag {
        if (node.isShort) {
            return ShortTag.valueOf(node.shortValue())
        }
        if (node.isInt) {
            return IntTag.valueOf(node.intValue())
        }
        if (node.isFloat) {
            return FloatTag.valueOf(node.floatValue())
        }
        if (node.isLong) {
            return LongTag.valueOf(node.longValue())
        }
        if (node.isDouble) {
            return DoubleTag.valueOf(node.doubleValue())
        }

        // Either a BigIntegerNode or a DecimalNode
        // We just use a double as default
        return DoubleTag.valueOf(node.doubleValue())
    }
}
