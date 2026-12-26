@file:Suppress("DEPRECATION_ERROR")

package org.valkyrienskies.mod.common.command

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import org.valkyrienskies.core.api.ships.Ship
import org.valkyrienskies.mod.common.command.arguments.ShipArgument as CurrentShipArgument
import org.valkyrienskies.mod.common.command.arguments.ShipSelector as CurrentShipSelector

@Deprecated(
    replaceWith = ReplaceWith("ShipArgument", "org.valkyrienskies.mod.common.command.arguments.ShipArgument"),
    message = "Moved to arguments package",
    level = DeprecationLevel.ERROR
)
abstract class ShipArgument internal constructor() : ArgumentType<CurrentShipSelector?> {
    abstract val selectorOnly: Boolean

    companion object {
        @JvmStatic
        fun selectorOnly(): ShipArgument = CurrentShipArgument.selectorOnly()

        @JvmStatic
        fun ships(): ShipArgument = CurrentShipArgument.ships()

        @JvmStatic
        fun getShips(context: CommandContext<CommandSourceStack>, argName: String): Set<Ship> =
            CurrentShipArgument.getShips(context, argName)

        @JvmStatic
        fun getShip(context: CommandContext<CommandSourceStack>, argName: String): Ship =
            CurrentShipArgument.getShip(context, argName)
    }
}
