package org.valkyrienskies.mod.forge.mixin.compat.gtceu;

import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "com.gregtechceu.gtceu.utils.GTUtil", remap = false)
public interface GTUtilInvoker {

    @Invoker("determineWrenchingSide")
    static Direction vs$determineWrenchingSide(final Direction face, final float x, final float y, final float z) {
        throw new AssertionError();
    }
}
