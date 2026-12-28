package org.valkyrienskies.mod.mixin.mod_compat.powergrid;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.world.MappedShipHit;

@Pseudo
@Mixin(targets = {
    "org.patryk3211.powergrid.electricity.wire.WireItem",
    "org.patryk3211.powergrid.electricity.wire.powercord.CordItem"
}, remap = false)
public abstract class MixinTerminalHit {
    @ModifyExpressionValue(
        method = "useOn",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;pick(DFZ)"
            + "Lnet/minecraft/world/phys/HitResult;", remap = true),
        require = 0
    )
    private static HitResult vs$terminalHit(final HitResult hit) {
        return hit instanceof MappedShipHit mapped ? mapped.getLocal() : hit;
    }
}
