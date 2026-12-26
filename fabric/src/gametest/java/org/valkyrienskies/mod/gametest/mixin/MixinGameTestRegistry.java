package org.valkyrienskies.mod.gametest.mixin;

import java.util.Collection;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.TestFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.gametest.FabricShipTests;

@Mixin(GameTestRegistry.class)
public abstract class MixinGameTestRegistry {
    @Inject(method = "getAllTestFunctions", at = @At("RETURN"), cancellable = true)
    private static void vs$selectShipTests(final CallbackInfoReturnable<Collection<TestFunction>> cir) {
        final var selected = cir.getReturnValue().stream()
            .filter(test -> FabricShipTests.BATCH.equals(test.getBatchName())).toList();
        if (selected.isEmpty()) {
            throw new IllegalStateException("No Valkyrien Skies GameTests registered");
        }
        cir.setReturnValue(selected);
    }
}
