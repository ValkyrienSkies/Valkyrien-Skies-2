package org.valkyrienskies.mod.mixin.mod_compat.powergrid;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "org.patryk3211.powergrid.electricity.wire.powercord.CordRenderer", remap = false)
public abstract class MixinCordRenderer {
    @ModifyExpressionValue(method = "renderPreview", at = @At(value = "INVOKE",
        target = "Lorg/patryk3211/powergrid/electricity/wire/powercord/ICordEndpoint;"
            + "getExactPosition"), require = 0)
    private static Vec3 vs$cordStart(final Vec3 start) {
        return VSGameUtilsKt.toWorldRenderCoordinates(Minecraft.getInstance().level, start);
    }
}
