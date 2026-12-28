package org.valkyrienskies.mod.forge.mixin.compat.fairylights;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.CompatUtil;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "me.paulf.fairylights.server.connection.Connection", remap = false)
public abstract class MixinConnection {
    @Shadow protected Level world;
    @Shadow private boolean updateCatenary;
    @Unique private Vec3 vs$previousEndpoint;

    @ModifyExpressionValue(method = "lambda$update$2", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/server/fastener/Fastener;getConnectionPoint()Lnet/minecraft/world/phys/Vec3;"),
        require = 0)
    private Vec3 vs$endpoint(final Vec3 end, @Local(argsOnly = true) final Vec3 start) {
        final Vec3 local = CompatUtil.INSTANCE.toRenderSpaceOf(world, end, VSGameUtilsKt.getShipManagingPos(world, start));
        if (local != end && !local.equals(vs$previousEndpoint)) {
            updateCatenary = true;
        }
        vs$previousEndpoint = local;
        return local;
    }

    @ModifyArg(method = "lambda$update$2", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/server/fastener/Fastener;resistSnap(Lnet/minecraft/world/phys/Vec3;)V"),
        require = 0)
    private Vec3 vs$pullFromAnchor(final Vec3 start) {
        return VSGameUtilsKt.toWorldCoordinates(world, start);
    }
}
