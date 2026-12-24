package org.valkyrienskies.mod.forge.mixin.compat.reconnectiblechains;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.entity.ChainCollisionEntity", remap = false)
public abstract class MixinChainCollisionEntity {
    @ModifyExpressionValue(method = "createCollision", at = @At(value = "INVOKE",
        target = "Lcom/evandev/connectiblechains/entity/Chainable;getChainHolder(Lcom/evandev/connectiblechains/entity/Chainable$ChainData;)Lnet/minecraft/world/entity/Entity;"),
        require = 0)
    private static Entity vs$stationaryHolder(final Entity holder, @Local(argsOnly = true) final Entity knot) {
        return holder != null && VSGameUtilsKt.getShipManaging(knot) == VSGameUtilsKt.getShipManaging(holder)
            ? holder : null;
    }
}
