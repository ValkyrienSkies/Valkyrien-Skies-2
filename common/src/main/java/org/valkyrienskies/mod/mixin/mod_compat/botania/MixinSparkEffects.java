package org.valkyrienskies.mod.mixin.mod_compat.botania;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "vazkii.botania.network.clientbound.BotaniaEffectPacket$Handler$1", remap = false)
public abstract class MixinSparkEffects {
    @ModifyExpressionValue(method = "run", at = {
        @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;", remap = true),
        @At(value = "INVOKE", target = "Lvazkii/botania/common/helper/VecHelper;fromEntityCenter")
    }, slice = @Slice(to = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;"
        + "subtract(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;", ordinal = 1, remap = true)), require = 0)
    private Vec3 vs$sparkPosition(final Vec3 pos) {
        return VSGameUtilsKt.toWorldRenderCoordinates(Minecraft.getInstance().level, pos);
    }

    @ModifyExpressionValue(method = "run", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;length()D",
        ordinal = 0, remap = true), require = 0)
    private double vs$beamLength(final double length) {
        return length > 1024 ? 0 : length;
    }
}
