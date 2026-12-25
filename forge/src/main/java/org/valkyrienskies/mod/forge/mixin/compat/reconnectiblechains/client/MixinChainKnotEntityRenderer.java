package org.valkyrienskies.mod.forge.mixin.compat.reconnectiblechains.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.client.render.entity.ChainKnotEntityRenderer", remap = false)
public abstract class MixinChainKnotEntityRenderer {
    @ModifyExpressionValue(method = "updateRenderState", at = {
        @At(value = "INVOKE", target = "Lcom/evandev/connectiblechains/entity/ChainKnotEntity;getChainPos(F)Lnet/minecraft/world/phys/Vec3;", ordinal = 1),
        @At(value = "INVOKE", target = "Lcom/evandev/connectiblechains/entity/Chainable;getChainPos(F)Lnet/minecraft/world/phys/Vec3;"),
        @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getRopeHoldPosition(F)Lnet/minecraft/world/phys/Vec3;", remap = true)
    }, require = 0)
    private Vec3 vs$relativeEndpoint(final Vec3 point, @Local final Level level, @Local(ordinal = 0) final Vec3 origin,
        @Share("moving") final LocalBooleanRef moving) {
        final Vec3 local = CompatUtil.INSTANCE.toRenderSpaceOf(level, point, VSGameUtilsKt.getShipManagingPos(level, origin));
        moving.set(local != point);
        return local;
    }

    @WrapOperation(method = "updateRenderState", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
        target = "Lcom/evandev/connectiblechains/client/render/entity/state/ChainKnotEntityRenderState$ChainData;useBaked:Z"),
        require = 0)
    private void vs$skipMovingCache(@Coerce final Object data, final boolean baked, final Operation<Void> original,
        @Share("moving") final LocalBooleanRef moving) {
        original.call(data, baked && !moving.get());
    }
}
