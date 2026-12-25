package org.valkyrienskies.mod.mixin.mod_compat.storagedrawers;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.MappedShipHit;

@Pseudo
@Mixin(targets = {
    "com.jaquadro.minecraft.storagedrawers.util.WorldUtils",
    "com.texelsaurus.minecraft.chameleon.util.WorldUtils"
}, remap = false)
public abstract class MixinWorldUtils {

    @ModifyExpressionValue(
        method = "rayTraceEyes",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;", remap = true),
        require = 0
    )
    private static Vec3 vs$worldDrawerCenter(final Vec3 center, final Level level) {
        return VSGameUtilsKt.toWorldCoordinates(level, center);
    }

    @ModifyReturnValue(method = "rayTraceEyes", at = @At("RETURN"), require = 0)
    private static BlockHitResult vs$drawerHit(final BlockHitResult hit) {
        return hit instanceof MappedShipHit mapped ? mapped.getLocal() : hit;
    }
}
