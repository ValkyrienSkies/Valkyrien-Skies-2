package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.Util
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.network.chat.Component
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.mod.api.toJOML
import org.valkyrienskies.mod.common.command.arguments.ShipArgument
import org.valkyrienskies.mod.common.schematic.VdexWrapper

object SchematicCommand {
    private fun guarded(ctx: CommandContext<CommandSourceStack>, block: () -> Int): Int {
        return try {
            block()
        } catch (t: Throwable) {
            t.printStackTrace()
            ctx.source.sendFailure(Component.literal("Schematic command failed: $t"))
            0
        }
    }

    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        vs.then(literal("schematic")
            .requires { it.hasPermission(2) }
            .then(literal("save")
                .then(argument("ship", ShipArgument.ships())
                    .then(argument("filename", StringArgumentType.word())
                        .executes { ctx ->
                            guarded(ctx) {
                                val ship = ShipArgument.getShip(ctx, "ship") as ServerShip
                                val filename = StringArgumentType.getString(ctx, "filename")

                                val metadata = VdexWrapper.saveShip(ctx.source.level, ship, filename, creator = ctx.source.player?.gameProfile?.name ?: "Unknown")

                                ctx.source.sendSuccess({
                                    Component.translatable("command.valkyrienskies.schematic.save.success", metadata.ships.size, filename, metadata.constraints.size)
                                }, true)

                                1
                            }
                        }
                    )
                )
            ).then(literal("load")
                .then(argument("filename", StringArgumentType.word())
                    .executes { ctx ->
                        guarded(ctx) {
                            val error = VdexWrapper.loadShip(ctx.source.level, ctx.source.position.toJOML(), StringArgumentType.getString(ctx, "filename"))
                            if (error == null) {
                                ctx.source.sendSuccess({
                                    Component.translatable("command.valkyrienskies.schematic.load.success")
                                }, false)

                                1
                            } else {
                                ctx.source.sendFailure(error)
                                0
                            }
                        }
                    }))
            .then(literal("ping")
                .executes { ctx ->
                    ctx.source.sendSuccess({ Component.literal("schematic ping v1") }, false)
                    1
                })
            .then(literal("open-folder")
                .executes { ctx ->
                    guarded(ctx) {
                        val server = ctx.source.level.server
                        if (server.isSingleplayer) {
                            Util.getPlatform().openFile(VdexWrapper.getSchematicDirectory(server).toFile())
                            ctx.source.sendSuccess({ Component.literal("Opened schematics folder") }, false)
                            1
                        } else {
                            ctx.source.sendFailure(Component.translatable("command.valkyrienskies.schematic.open_folder.server"))
                            0
                        }
                    }
                })
        )
    }
}
