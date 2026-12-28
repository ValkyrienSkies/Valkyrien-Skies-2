package org.valkyrienskies.mod.common.command.commands

import com.mojang.brigadier.arguments.IntegerArgumentType.getInteger
import com.mojang.brigadier.arguments.IntegerArgumentType.integer
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.network.chat.Component
import org.valkyrienskies.core.internal.world.VsiPhysicsTicks
import org.valkyrienskies.mod.common.debug.DebugRendererMode
import org.valkyrienskies.mod.common.debug.ShipDebugService
import org.valkyrienskies.mod.common.vsPipeline

object DebugCommand {
    fun register(vs: LiteralArgumentBuilder<CommandSourceStack>) {
        val renderer = literal("renderer").executes { setMode(it.source, null) }
        for (mode in DebugRendererMode.values()) {
            renderer.then(literal(mode.commandName).executes { setMode(it.source, mode) })
        }
        val physics = literal("physics")
            .executes { status(it.source) }
            .then(literal("query").executes { status(it.source) })
            .then(literal("freeze").executes { freeze(it.source, true) })
            .then(literal("unfreeze").executes { freeze(it.source, false) })
            .then(literal("step")
                .executes { step(it.source, 1) }
                .then(literal("stop").executes { step(it.source, 0) })
                .then(argument("ticks", integer(1)).executes { step(it.source, getInteger(it, "ticks")) }))
            .then(literal("rate")
                .executes { status(it.source) }
                .then(literal("reset").executes { rate(it.source, null) })
                .then(argument("ticksPerSecond", integer(1, VsiPhysicsTicks.MAX_RATE))
                    .executes { rate(it.source, getInteger(it, "ticksPerSecond")) }))
        vs.then(literal("debug").requires { it.hasPermission(2) }.then(renderer).then(physics))
    }

    private fun status(source: CommandSourceStack): Int {
        val ticks = source.server.vsPipeline.physicsTicks
        val state = if (ticks.frozen) "frozen" else "running"
        source.sendSuccess({ Component.translatable(
            "command.valkyrienskies.debug.physics.$state", ticks.targetRate, ticks.remainingSteps,
        ) }, false)
        return ticks.targetRate
    }

    private fun freeze(source: CommandSourceStack, frozen: Boolean): Int {
        source.server.vsPipeline.physicsTicks.setFrozen(frozen)
        return status(source)
    }

    private fun step(source: CommandSourceStack, count: Int): Int {
        if (!source.server.vsPipeline.physicsTicks.step(count)) {
            source.sendFailure(Component.translatable("command.valkyrienskies.debug.physics.freeze_first"))
            return 0
        }
        source.sendSuccess({ Component.translatable("command.valkyrienskies.debug.physics.steps", count) }, false)
        return 1
    }

    private fun rate(source: CommandSourceStack, rate: Int?): Int {
        source.server.vsPipeline.physicsTicks.setRate(rate)
        return status(source)
    }

    private fun setMode(source: CommandSourceStack, value: DebugRendererMode?): Int {
        val mode = ShipDebugService.setMode(source.playerOrException, value)
        source.sendSuccess({ Component.translatable(
            "command.valkyrienskies.debug.renderer.${mode.commandName}",
        ) }, false)
        return 1
    }
}
