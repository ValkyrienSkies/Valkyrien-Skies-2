package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.arguments.LongArgumentType.getLong
import com.mojang.brigadier.arguments.LongArgumentType.longArg
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.commands.arguments.coordinates.Vec3Argument
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component.translatable
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.internal.world.QuarantinedShip
import org.valkyrienskies.core.internal.world.ShipRecovery
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.isBlockInShipyard
import org.valkyrienskies.mod.common.shipObjectWorld
import org.valkyrienskies.mod.common.util.toJOML

@OptIn(GameTickOnly::class)
object RecoverCommand {
    private const val MESSAGE = "command.valkyrienskies.recover"

    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        vs.then(literal("recover")
            .requires { it.hasPermission(maxOf(2, VSGameConfig.SERVER.Commands.teleportShipCommandPerms)) }
            .executes { list(it.source) }
            .then(argument("id", longArg(0))
                .suggests { context, builder ->
                    val ships = context.source.recovery?.quarantinedShips().orEmpty()
                    SharedSuggestionProvider.suggest(ships.map { it.id.toString() }, builder)
                }
                .then(argument("position", Vec3Argument.vec3()).executes {
                    recover(it.source, getLong(it, "id"), Vec3Argument.getVec3(it, "position"))
                })))
    }

    private val CommandSourceStack.recovery get() = server.shipObjectWorld as? ShipRecovery
    private val QuarantinedShip.dimensionName get() = dimension.removePrefix("minecraft:dimension:")

    private fun list(source: CommandSourceStack): Int {
        val ships = source.recovery?.quarantinedShips().orEmpty()
        if (ships.isEmpty()) {
            source.sendSuccess({ translatable("$MESSAGE.empty") }, false)
            return 0
        }
        for (ship in ships) {
            source.sendSuccess({ translatable("$MESSAGE.entry", ship.id, ship.name, ship.dimensionName) }, false)
        }
        source.sendSuccess({ translatable("$MESSAGE.usage") }, false)
        return ships.size
    }

    private fun recover(source: CommandSourceStack, id: Long, position: Vec3): Int {
        val recovery = source.recovery
        val ship = recovery?.quarantinedShips()?.singleOrNull { it.id == id }
        val level = source.level
        val destination = position.toJOML()
        when {
            recovery == null || ship == null -> source.sendFailure(translatable("$MESSAGE.unknown", id))
            ship.dimension != level.dimensionId -> source.sendFailure(translatable("$MESSAGE.dimension", id, ship.dimensionName))
            !destination.isFinite || !Level.isInSpawnableBounds(BlockPos.containing(position)) ||
                !level.worldBorder.isWithinBounds(position.x, position.z) || level.isBlockInShipyard(position) ->
                source.sendFailure(translatable("$MESSAGE.position"))
            recovery.recoverShip(id, ship.dimension, destination) == null ->
                source.sendFailure(translatable("$MESSAGE.failed", id))
            else -> {
                source.sendSuccess({ translatable("$MESSAGE.success", id, ship.name, position.toString()) }, true)
                return 1
            }
        }
        return 0
    }
}
