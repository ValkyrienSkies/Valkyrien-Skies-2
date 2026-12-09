package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.network.chat.Component.translatable
import org.valkyrienskies.core.api.ships.LoadedServerShip
import org.valkyrienskies.mod.common.command.arguments.ShipArgument
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.util.CollisionDisablerAttachment

object CollisionCommand {
    private const val COLLISION_MESSAGE = "command.valkyrienskies.collision"

    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        vs.then(literal("collision")
            .requires { it.hasPermission(VSGameConfig.SERVER.Commands.collisionCommandPerms) }
            .then(literal("enable")
                .then(argument("shipA", ShipArgument.ships())
                    .then(argument("shipB", ShipArgument.ships())
                        .executes { setCollision(it, false) }
                    )
                )
            )
            .then(literal("disable")
                .then(argument("shipA", ShipArgument.ships())
                    .then(argument("shipB", ShipArgument.ships())
                        .executes { setCollision(it, true) }
                    )
                )
            )
        )
    }

    private fun setCollision(context: CommandContext<CommandSourceStack>, disable: Boolean): Int {
        val shipA = ShipArgument.getShip(context, "shipA")
        val shipB = ShipArgument.getShip(context, "shipB")
        if (shipA.id == shipB.id) return 1

        if (shipA is LoadedServerShip) {
            val attachment = shipA.getOrPutAttachment(CollisionDisablerAttachment::class.java, { CollisionDisablerAttachment() })
            attachment.set(shipB.id, disable)
        }

        context.source.sendSuccess(
            {
                translatable(
                    COLLISION_MESSAGE,
                    if (disable) "Disabled" else "Enabled",
                    shipA.slug,
                    shipB.slug
                )
            }, true
        )

        return 1
    }
}
