package org.valkyrienskies.mod.mixin.mod_compat.refurbished_furniture;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.mrcrayfish.furniture.refurbished.network.play.ServerPlayHandler", remap = false)
public abstract class MixinServerPlayHandler {
    @ModifyExpressionValue(
        method = "handleMessageDeleteLink",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getCenter()Lnet/minecraft/world/phys/Vec3;",
            remap = true),
        require = 0
    )
    private static Vec3 vs$linkEndpoint(Vec3 pos, @Local(argsOnly = true) ServerPlayer player) {
        return VSGameUtilsKt.toWorldCoordinates(player.level(), pos);
    }
}
