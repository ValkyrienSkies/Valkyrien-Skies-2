package org.valkyrienskies.mod.forge.mixin.compat.legendarysurvivaloverhaul;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "sfiomn.legendarysurvivaloverhaul.util.WorldUtil", remap = false)
public abstract class MixinWorldUtil {
    @WrapOperation(
        method = {"isPlayerOrPosUndercover", "isRainingOrSnowingAt"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;canSeeSky(Lnet/minecraft/core/BlockPos;)Z",
            remap = true),
        require = 0
    )
    private static boolean vs$shipShelter(final Level level, final BlockPos pos, final Operation<Boolean> original) {
        return VSGameUtilsKt.shipAwareCanSeeSky(level, pos);
    }
}
