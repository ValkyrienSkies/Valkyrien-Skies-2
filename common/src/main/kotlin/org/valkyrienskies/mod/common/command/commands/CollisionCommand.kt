package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.network.chat.Component.translatable
import org.valkyrienskies.core.internal.ships.VsiServerShip
import org.valkyrienskies.mod.common.command.arguments.ShipArgument
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.util.CollisionDisablerAttachment

object CollisionCommand {
    private const val COLLISION_MESSAGE = "command.valkyrienskies.collision"

    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        vs.then(literal("collision")
            .requires { it.hasPermission(VSGameConfig.SERVER.Commands.collisionCommandPerms) }
            .then(literal("enable")
                .then(argument("shipsA", ShipArgument.ships())
                    .then(argument("shipsB", ShipArgument.ships())
                        .executes { setCollisionShip(it, false) }
                    )
                    .then(literal("world")
                        .executes { setCollisionWorld(it, false) }
                    )
                )
            )
            .then(literal("disable")
                .then(argument("shipsA", ShipArgument.ships())
                    .then(argument("shipsB", ShipArgument.ships())
                        .executes { setCollisionShip(it, true) }
                    )
                    .then(literal("world")
                        .executes { setCollisionWorld(it, true) }
                    )
                )
            )
        )
    }

    private fun setCollisionShip(context: CommandContext<CommandSourceStack>, disable: Boolean): Int {
        val shipsA = ShipArgument.getShips(context, "shipsA")
        val shipsB = ShipArgument.getShips(context, "shipsB")

        for (ship in shipsA) {
            if (ship !is VsiServerShip) continue
            for (other in shipsB) {
                if (other is VsiServerShip) CollisionDisablerAttachment.setPair(ship, other, disable)
            }
        }

        context.source.sendSuccess(
            {
                translatable(
                    COLLISION_MESSAGE,
                    if (disable) "Disabled" else "Enabled",
                    if (shipsA.size == 1) shipsA.first().slug else "(${shipsA.size} ships)",
                    if (shipsB.size == 1) shipsB.first().slug else "(${shipsB.size} ships)"
                )
            },
            true
        )

        return 1
    }

    private fun setCollisionWorld(context: CommandContext<CommandSourceStack>, disable: Boolean): Int {
        val shipsA = ShipArgument.getShips(context, "shipsA")

        for (ship in shipsA) {
            if (ship is VsiServerShip) CollisionDisablerAttachment.setPair(ship, null, disable)
        }

        context.source.sendSuccess(
            {
                translatable(
                    COLLISION_MESSAGE,
                    if (disable) "Disabled" else "Enabled",
                    if (shipsA.size == 1) shipsA.first().slug else "(${shipsA.size} ships)",
                    "World"
                )
            },
            true
        )

        return 1
    }
}
