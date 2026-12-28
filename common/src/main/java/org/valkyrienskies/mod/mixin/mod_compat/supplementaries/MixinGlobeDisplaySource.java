package org.valkyrienskies.mod.mixin.mod_compat.supplementaries;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkContext;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "net.mehvahdjukaar.supplementaries.integration.create.GlobeDisplaySource", remap = false)
public abstract class MixinGlobeDisplaySource {
    @ModifyExpressionValue(method = "provideLine", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/redstone/displayLink/DisplayLinkContext;getSourcePos()Lnet/minecraft/core/BlockPos;"),
        require = 0)
    private BlockPos vs$worldPosition(final BlockPos pos, @Local(argsOnly = true) final DisplayLinkContext context) {
        return BlockPos.containing(VSGameUtilsKt.toWorldCoordinates(context.level(), pos.getCenter()));
    }
}
