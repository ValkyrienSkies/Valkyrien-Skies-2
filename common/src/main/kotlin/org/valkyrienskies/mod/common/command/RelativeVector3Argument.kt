@file:Suppress("DEPRECATION_ERROR")

package org.valkyrienskies.mod.common.command

import com.mojang.brigadier.StringReader
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import net.minecraft.commands.CommandSourceStack
import org.valkyrienskies.mod.common.command.arguments.RelativeVector3 as CurrentVector
import org.valkyrienskies.mod.common.command.arguments.RelativeVector3Argument as CurrentArgument

@Deprecated(
    replaceWith = ReplaceWith("RelativeVector3Argument", "org.valkyrienskies.mod.common.command.arguments.RelativeVector3Argument"),
    message = "Moved to arguments package",
    level = DeprecationLevel.ERROR
)
open class RelativeVector3Argument : ArgumentType<CurrentVector> {
    override fun parse(reader: StringReader): CurrentVector = CurrentArgument.relativeVector3().parse(reader)

    override fun <S> listSuggestions(context: CommandContext<S>?, builder: SuggestionsBuilder) =
        CurrentArgument.relativeVector3().listSuggestions(context, builder)

    override fun getExamples() = CurrentArgument.relativeVector3().examples

    companion object {
        @JvmStatic
        fun relativeVector3(): RelativeVector3Argument = CurrentArgument.relativeVector3()

        @JvmStatic
        fun getRelativeVector3(context: CommandContext<CommandSourceStack>, name: String?): RelativeVector3 =
            RelativeVector3(CurrentArgument.getRelativeVector3(context, name))
    }
}
