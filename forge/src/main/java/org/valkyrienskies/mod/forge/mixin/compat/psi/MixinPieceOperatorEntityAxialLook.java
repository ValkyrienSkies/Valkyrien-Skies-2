package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = "vazkii.psi.common.spell.operator.entity.PieceOperatorEntityAxialLook", remap = false)
public abstract class MixinPieceOperatorEntityAxialLook {
    @ModifyReturnValue(method = "execute", at = @At("RETURN"), require = 0)
    private Object vs$rememberView(final Object result, @Local final Vec3 view) {
        if (result instanceof ShipSpellContext.AxialLook look) look.vs$setView(view);
        return result;
    }
}
