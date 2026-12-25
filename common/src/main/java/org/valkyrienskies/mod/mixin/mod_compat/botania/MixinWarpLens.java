package org.valkyrienskies.mod.mixin.mod_compat.botania;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "vazkii.botania.common.item.lens.WarpLens", remap = false)
public abstract class MixinWarpLens {
    @ModifyExpressionValue(method = "collideBurst", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/BlockPos;getCenter()Lnet/minecraft/world/phys/Vec3;", remap = true), require = 0)
    private Vec3 vs$worldDestination(final Vec3 destination, @Local final Level level) {
        return VSGameUtilsKt.toWorldCoordinates(level, destination);
    }
}
