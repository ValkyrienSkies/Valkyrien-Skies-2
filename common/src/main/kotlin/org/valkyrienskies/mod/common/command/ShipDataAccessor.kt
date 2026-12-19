package org.valkyrienskies.mod.common.command

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.NullNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.serialization.JsonOps
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.NbtPathArgument
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.NbtUtils
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.server.commands.data.DataAccessor
import net.minecraft.server.commands.data.DataCommands
import org.joml.Matrix4dc
import org.joml.Vector3d
import org.joml.Vector3dc
import org.joml.primitives.AABBd
import org.joml.primitives.AABBdc
import org.joml.primitives.AABBic
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.util.toAABBd
import org.valkyrienskies.mod.common.allShips
import org.valkyrienskies.mod.common.command.arguments.ShipArgument
import org.valkyrienskies.mod.common.vsCore
import java.util.Locale
import java.util.function.Function

class ShipDataAccessor(private val storage: ShipDataAccessorStorage) : DataAccessor {
    data class ShipDataAccessorStorage(val ship: ServerShip, val nbt: JsonNode)

    @Throws(CommandSyntaxException::class)
    override fun setData(arg: CompoundTag) {
        throw SimpleCommandExceptionType(Component.translatable("commands.data.ship.not_allowed")).create()
    }

    override fun getData(): CompoundTag {
        val ship = this.storage.ship

        val tag = CompoundTag()
        tag.putLong("id", ship.id)
        tag.putString("slug", ship.slug ?: "")
        tag.putString("dimension", ship.chunkClaimDimension)
        tag.putBoolean("static", ship.isStatic)

        val transform = CompoundTag()
        transform.putVector3d("angularVelocity", ship.angularVelocity)
        transform.putVector3d("velocity", ship.velocity)
        transform.putVector3d("positionInWorld", ship.transform.positionInWorld)
        transform.putVector3d("positionInShip", ship.transform.positionInShip)
        transform.putVector3d("scale", ship.transform.scaling)
        transform.putVector3d("rotationXYZ", ship.transform.rotation.getEulerAnglesXYZ(Vector3d()))

        transform.put("shipToWorld", matrixToTag(ship.shipToWorld))
        transform.put("worldToShip", matrixToTag(ship.worldToShip))

        transform.put("shipAABB", aabbToTag(ship.shipAABB))
        transform.put("worldAABB", aabbToTag(ship.worldAABB))

        tag.put("transform", transform)

        var jsonNode = this.storage.nbt
        if (jsonNode == NullNode.getInstance()) {
            jsonNode = ObjectNode(JsonNodeFactory(false))
        }

        val json = JsonParser.parseString(jsonNode.toString())

        val jsonAsTag = JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, stripNulls(json))
        tag.put("attachmentData", jsonAsTag)

        return tag
    }

    private fun CompoundTag.putVector3d(key: String, vec: Vector3dc) {
        val newTag = CompoundTag()
        newTag.putDouble("x", vec.x())
        newTag.putDouble("y", vec.y())
        newTag.putDouble("z", vec.z())
        this.put(key, newTag)
    }

    /**
     * Is encoding the whole matrix into nbt necessary? Absolutely not.
     * Will there be a one (1) nerd out there who will find this useful? Maybe.
     * So why not encode it anyway :D
     */
    private fun matrixToTag(mat: Matrix4dc): CompoundTag {
        val tag = CompoundTag()
        tag.putDouble("m00", mat.m00())
        tag.putDouble("m01", mat.m01())
        tag.putDouble("m02", mat.m02())
        tag.putDouble("m03", mat.m03())
        tag.putDouble("m10", mat.m10())
        tag.putDouble("m11", mat.m11())
        tag.putDouble("m12", mat.m12())
        tag.putDouble("m13", mat.m13())
        tag.putDouble("m20", mat.m20())
        tag.putDouble("m21", mat.m21())
        tag.putDouble("m22", mat.m22())
        tag.putDouble("m23", mat.m23())
        tag.putDouble("m30", mat.m30())
        tag.putDouble("m31", mat.m31())
        tag.putDouble("m32", mat.m32())
        tag.putDouble("m33", mat.m33())
        return tag
    }

    private fun aabbToTag(box: AABBic?): CompoundTag {
        return aabbToTag(box?.toAABBd(AABBd()))
    }

    private fun aabbToTag(box: AABBdc?): CompoundTag {
        val tag = CompoundTag()
        box ?: return tag

        tag.putDouble("minX", box.minX())
        tag.putDouble("minY", box.minY())
        tag.putDouble("minZ", box.minZ())
        tag.putDouble("maxX", box.maxX())
        tag.putDouble("maxY", box.maxY())
        tag.putDouble("maxZ", box.maxZ())

        return tag
    }

    /**
     * CompoundTags can't handle null values very well.
     * The jackson-serialized `null` just crashes,
     * while the GSON-serialized JsonNull causes the entire tag to end early.
     * So we just replace null values with {}
     */
    fun stripNulls(e: JsonElement?): JsonElement {
        if (e == null || e.isJsonNull) return JsonObject()

        if (e.isJsonObject) {
            val out = JsonObject()
            for (en in e.asJsonObject.entrySet()) {
                out.add(en.key, stripNulls(en.value))
            }
            return out
        }

        if (e.isJsonArray) {
            val out = JsonArray()
            for (el in e.asJsonArray) {
                out.add(stripNulls(el))
            }
            return out
        }
        return e
    }

    override fun getModifiedSuccess(): Component {
        return Component.translatable("commands.data.ship.not_allowed").withStyle(ChatFormatting.RED)
    }

    override fun getPrintSuccess(arg: Tag): Component {
        return Component.translatable(
            "commands.data.ship.query", *arrayOf<Any>(this.storage.ship.slug ?: "☐", NbtUtils.toPrettyComponent(arg))
        )
    }

    override fun getPrintSuccess(arg: NbtPathArgument.NbtPath, d: Double, i: Int): Component {
        return Component.translatable(
            "commands.data.entity.get",
            *arrayOf(arg, this.storage.ship.slug ?: "☐", String.format(Locale.ROOT, "%.2f", d), i)
        )
    }

    companion object {
        val PROVIDER: Function<String, DataCommands.DataProvider> = Function { string: String ->
            object : DataCommands.DataProvider {
                @Throws(CommandSyntaxException::class)
                override fun access(commandContext: CommandContext<CommandSourceStack>): DataAccessor {
                    val ship = ShipArgument.getShip(commandContext, string) as ServerShip
                    val shipData = commandContext.source.level.allShips.getById(ship.id)!!

                    val storage = ShipDataAccessorStorage(ship, vsCore.serializeShipPersistentData(shipData))
                    return ShipDataAccessor(storage)
                }

                override fun wrap(
                    argumentBuilder: ArgumentBuilder<CommandSourceStack, *>,
                    function: Function<ArgumentBuilder<CommandSourceStack, *>, ArgumentBuilder<CommandSourceStack, *>>
                ): ArgumentBuilder<CommandSourceStack, *> {
                    return argumentBuilder.then(
                        Commands.literal("ship").then(
                            function.apply(
                                Commands.argument(string, ShipArgument.ships())
                            )
                        )
                    )
                }
            }
        }
    }
}
