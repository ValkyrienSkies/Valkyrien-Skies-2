package org.valkyrienskies.mod.common.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.exceptions.CommandSyntaxException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.minecraft.SharedConstants
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.Bootstrap
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import org.joml.Vector3d
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.valkyrienskies.core.api.ships.ServerShip
import org.valkyrienskies.core.api.util.GameTickOnly
import org.valkyrienskies.core.internal.world.QuarantinedShip
import org.valkyrienskies.core.internal.world.ShipRecovery
import org.valkyrienskies.core.internal.world.VsiServerShipWorld
import org.valkyrienskies.mod.common.IShipObjectWorldServerProvider
import org.valkyrienskies.mod.common.command.commands.RecoverCommand
import org.valkyrienskies.mod.common.util.DimensionIdProvider

@OptIn(GameTickOnly::class)
class RecoverCommandTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }

    private val dispatcher = CommandDispatcher<CommandSourceStack>().apply {
        val vs = LiteralArgumentBuilder.literal<CommandSourceStack>("vs")
        RecoverCommand.register(vs)
        register(vs)
    }
    private val source = mockk<CommandSourceStack>(relaxUnitFun = true)

    @Test
    fun `non operators cannot list or recover ships`() {
        every { source.hasPermission(any()) } returns false
        for (command in listOf("vs recover", "vs recover 42 ~ ~ ~")) {
            assertThrows(CommandSyntaxException::class.java) { dispatcher.execute(command, source) }
        }
        verify(exactly = 0) { source.server }
    }

    @Test
    fun `recovery uses the original dimension and an explicit position inside the border`() {
        val server = mockk<MinecraftServer>(moreInterfaces = arrayOf(IShipObjectWorldServerProvider::class))
        val level = mockk<ServerLevel>(moreInterfaces = arrayOf(DimensionIdProvider::class))
        val world = mockk<VsiServerShipWorld>(moreInterfaces = arrayOf(ShipRecovery::class))
        val recovery = world as ShipRecovery
        val id = 5_000_000_000L
        every { source.hasPermission(2) } returns true
        every { source.server } returns server
        every { source.level } returns level
        every { source.position } returns Vec3(1.0, 64.0, 2.0)
        every { level.server } returns server
        every { (server as IShipObjectWorldServerProvider).shipObjectWorld } returns world
        every { (level as DimensionIdProvider).dimensionId } returns "nether"
        every { recovery.quarantinedShips() } returns listOf(QuarantinedShip(id, "Barque", "overworld"))
        assertEquals(1, dispatcher.execute("vs recover", source))
        val suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("vs recover ", source)).get()
        assertEquals(listOf(id.toString()), suggestions.list.map { it.text })
        assertEquals(0, dispatcher.execute("vs recover 1 ~ ~ ~", source))
        assertEquals(0, dispatcher.execute("vs recover $id ~ ~ ~", source))
        every { (level as DimensionIdProvider).dimensionId } returns "overworld"
        every { level.worldBorder.isWithinBounds(1.0, 2.0) } returns false
        assertEquals(0, dispatcher.execute("vs recover $id ~ ~ ~", source))
        every { level.worldBorder.isWithinBounds(1.0, 2.0) } returns true
        every { world.isBlockInShipyard(1, 64, 2, "overworld") } returns true
        assertEquals(0, dispatcher.execute("vs recover $id ~ ~ ~", source))
        verify(exactly = 0) { recovery.recoverShip(any(), any(), any()) }

        every { world.isBlockInShipyard(1, 64, 2, "overworld") } returns false
        every { recovery.recoverShip(id, "overworld", Vector3d(1.0, 64.0, 2.0)) } returns mockk<ServerShip>()
        assertEquals(1, dispatcher.execute("vs recover $id ~ ~ ~", source))
        verify(exactly = 1) { recovery.recoverShip(id, "overworld", Vector3d(1.0, 64.0, 2.0)) }
    }
}
