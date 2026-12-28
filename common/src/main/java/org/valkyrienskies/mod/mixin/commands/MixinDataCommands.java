package org.valkyrienskies.mod.mixin.commands;

import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Function;
import net.minecraft.server.commands.data.DataCommands;
import net.minecraft.server.commands.data.DataCommands.DataProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.command.ShipDataAccessor;

@Mixin(DataCommands.class)
public class MixinDataCommands {

    @WrapOperation(
        method = "<clinit>",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/common/collect/ImmutableList;of(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Lcom/google/common/collect/ImmutableList;"
        )
    )
    private static ImmutableList<Function<String, DataProvider>> addProvider(
        Object a, Object b, Object c,
        Operation<ImmutableList<Function<String, DataProvider>>> original) {

        return ImmutableList.<Function<String, DataCommands.DataProvider>>builder()
            .addAll(original.call(a, b, c))
            .add(ShipDataAccessor.Companion.getPROVIDER())
            .build();
    }
}
