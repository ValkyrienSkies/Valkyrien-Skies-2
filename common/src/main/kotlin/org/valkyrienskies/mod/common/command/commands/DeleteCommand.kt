package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.network.chat.Component
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.assembly.ShipAssembler
import org.valkyrienskies.mod.common.command.arguments.ShipArgument
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.dimensionId
import org.valkyrienskies.mod.common.shipObjectWorld

object DeleteCommand {
    private const val DELETED_SHIPS_MESSAGE = "command.valkyrienskies.delete.success"
    private const val DELETED_ONE_SHIP_MESSAGE = "command.valkyrienskies.delete.success_one"
    private const val GET_SHIP_FAIL_MESSAGE = "command.valkyrienskies.get_ship.fail"

    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        vs.then(literal("delete")
            .requires{ it.hasPermission(VSGameConfig.SERVER.Commands.deleteShipCommandPerms)}
            .then(argument("ships", ShipArgument.ships())
                .executes {
                    deleteShip(it, ShipArgument.getShips(it, "ships").toList() as List<ServerShip>)
                }.then(argument("deleteConnected", BoolArgumentType.bool())
                    .executes {
                        deleteShip(it, ShipArgument.getShips(it, "ships").toList() as List<ServerShip>, BoolArgumentType.getBool(it, "deleteConnected"))
                    }.then(argument("deleteBlocks", BoolArgumentType.bool())
                        .executes {
                            deleteShip(it, ShipArgument.getShips(it, "ships").toList() as List<ServerShip>, BoolArgumentType.getBool(it, "deleteConnected"), BoolArgumentType.getBool(it, "deleteBlocks"))
                        }
                    )
                )
            )
        )
    }

    fun deleteShip(context: CommandContext<CommandSourceStack>, r: List<ServerShip>, deleteConnected: Boolean = false, deleteBlocks: Boolean = false): Int {
        val level = context.source.level
        val ships = mutableListOf<ServerShip>()
        ships.addAll(r)

        if (deleteConnected) {
            val gtpa = ValkyrienSkiesMod.getOrCreateGTPA(level.dimensionId)
            val seen = r.mapTo(mutableSetOf()) { it.id }
            r.forEach { ship ->
                gtpa.getAllConnectedShips(ship.id).forEach { connected ->
                    if (seen.add(connected)) {
                        level.shipObjectWorld.allShips.getById(connected)?.let(ships::add)
                    }
                }
            }
        }

        val deletedShips = ships.filter { ship ->
            ShipAssembler.deleteShip(level, ship, deleteBlocks, dropBlocks = false) > 0
        }

        if (deletedShips.isEmpty()) {
            context.source.sendFailure(Component.translatable(GET_SHIP_FAIL_MESSAGE))
            return 0
        }
        if (deletedShips.size == 1) {
            context.source.sendSuccess(
                {
                    Component.translatable(DELETED_ONE_SHIP_MESSAGE, deletedShips.single().slug)
                }, true
            )
        } else {
            context.source.sendSuccess(
                {
                    Component.translatable(DELETED_SHIPS_MESSAGE, deletedShips.size)
                }, true
            )
        }

        return deletedShips.size
    }
}
