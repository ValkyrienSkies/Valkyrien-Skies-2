package org.valkyrienskies.mod.mixin.feature.entity_collision;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(EntityCollisionContext.class)
public abstract class MixinEntityCollisionContext {
    @Shadow @Final @Nullable private Entity entity;

    @ModifyExpressionValue(method = "isAbove", at = @At(value = "FIELD",
        target = "Lnet/minecraft/world/phys/shapes/EntityCollisionContext;entityBottom:D"))
    private double vs$collisionBottom(final double bottom, @Local(argsOnly = true) final BlockPos pos) {
        return VSGameUtilsKt.collisionBottomInBlockSpace(entity, pos, bottom);
    }
}
