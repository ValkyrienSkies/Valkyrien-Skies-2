package org.valkyrienskies.mod.forge.mixin.compat.reconnectiblechains;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.CompatUtil;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.util.ChainRaycastHelper", remap = false)
public abstract class MixinChainRaycastHelper {
    @ModifyExpressionValue(method = {"raycastChains*", "tryPlaceBunting", "tryPlaceBanner", "tryPlaceHanging", "tryRemoveDecoration"},
        at = {
            @At(value = "INVOKE", target = "Lcom/evandev/connectiblechains/entity/Chainable;getChainPos(F)Lnet/minecraft/world/phys/Vec3;"),
            @At(value = "INVOKE", target = "Lcom/evandev/connectiblechains/entity/ChainKnotEntity;getChainPos(F)Lnet/minecraft/world/phys/Vec3;")
        }, require = 0)
    private static Vec3 vs$pointInRaySpace(final Vec3 point, @Local(argsOnly = true) final Player player) {
        return CompatUtil.INSTANCE.toSameSpaceAs(player.level(), point, player.position());
    }
}
