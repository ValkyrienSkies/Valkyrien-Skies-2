@file:Suppress("DEPRECATION_ERROR")

package org.valkyrienskies.mod.common.command

import com.mojang.brigadier.StringReader
import com.mojang.brigadier.context.CommandContext
import io.mockk.every
import io.mockk.mockk
import net.minecraft.commands.CommandSourceStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.valkyrienskies.mod.common.command.arguments.RelativeVector3 as CurrentVector
import org.valkyrienskies.mod.common.command.arguments.RelativeVector3Argument as CurrentVectorArgument
import org.valkyrienskies.mod.common.command.arguments.ShipArgument as CurrentShipArgument

class LegacyArgumentTest {
    @Test
    fun legacyFactoriesReturnRegisteredArgumentClasses() {
        assertEquals(CurrentShipArgument::class.java, ShipArgument.ships().javaClass)
        assertFalse(ShipArgument.ships().selectorOnly)
        assertTrue(ShipArgument.selectorOnly().selectorOnly)
        assertEquals(CurrentVectorArgument::class.java, RelativeVector3Argument.relativeVector3().javaClass)
    }

    @Test
    fun legacyVectorLookupAcceptsCurrentParserOutput() {
        val context = mockk<CommandContext<CommandSourceStack>>()
        val vector = RelativeVector3Argument.relativeVector3().parse(StringReader("(~10 20 ~-5)"))
        assertEquals(vector, RelativeVector3Argument().parse(StringReader("(~10 20 ~-5)")))
        every { context.getArgument("rotation", CurrentVector::class.java) } returns vector

        val old = RelativeVector3Argument.getRelativeVector3(context, "rotation")
        assertEquals(vector.toEulerRotation(5.0, 6.0, 7.0), old.toEulerRotation(5.0, 6.0, 7.0))
    }
}
