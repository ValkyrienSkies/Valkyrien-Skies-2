package org.valkyrienskies.mod.mixin.mod_compat.reconnectiblechains.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.HashSet;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.reconnectiblechains.ChainRenderData;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.client.render.entity.ChainKnotEntityRenderer", remap = false)
public abstract class MixinChainKnotEntityRenderer {
    @WrapOperation(method = "updateRenderState", at = @At(value = "INVOKE",
        target = "Ljava/util/HashSet;add(Ljava/lang/Object;)Z"), require = 0)
    private boolean vs$prepareSpan(HashSet<?> links, Object data, Operation<Boolean> original,
        @Coerce Entity knot, @Coerce Object state, float tick) {
        if (data instanceof ChainRenderData chain) chain.vs$prepareChain(knot, tick);
        return original.call(links, data);
    }

    @Inject(method = "renderChainLink", at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V", remap = true, shift = At.Shift.AFTER), require = 0)
    private void vs$alignSpan(PoseStack pose, MultiBufferSource buffers, @Coerce Object data, CallbackInfo ci) {
        if (data instanceof ChainRenderData chain) chain.vs$alignChain(pose);
    }
}
