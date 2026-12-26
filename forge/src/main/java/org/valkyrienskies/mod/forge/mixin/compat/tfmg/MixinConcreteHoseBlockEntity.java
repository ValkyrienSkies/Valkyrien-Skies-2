package org.valkyrienskies.mod.forge.mixin.compat.tfmg;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.compat.create.HoseTarget;

@Pseudo
@Mixin(targets = "com.drmangotea.tfmg.content.machinery.misc.concrete_hose.ConcreteHoseBlockEntity", remap = false)
public abstract class MixinConcreteHoseBlockEntity {
    @Unique
    private static final BooleanProperty vs$concrete = BooleanProperty.create("concretelogged");

    @ModifyExpressionValue(
        method = "lambda$new$0",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below(I)Lnet/minecraft/core/BlockPos;",
            remap = true),
        require = 0
    )
    private BlockPos vs$fillRoot(final BlockPos target) {
        final BlockEntity hose = (BlockEntity) (Object) this;
        return HoseTarget.fillRoot(hose.getLevel(), hose.getBlockPos(), target, vs$concrete);
    }

    @ModifyExpressionValue(
        method = {"onSpeedChanged", "tick", "lazyTick"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below(I)Lnet/minecraft/core/BlockPos;",
            remap = true),
        require = 0
    )
    private BlockPos vs$hoseTarget(final BlockPos target) {
        final BlockEntity hose = (BlockEntity) (Object) this;
        return HoseTarget.resolve(hose.getLevel(), hose.getBlockPos(), target);
    }
}
