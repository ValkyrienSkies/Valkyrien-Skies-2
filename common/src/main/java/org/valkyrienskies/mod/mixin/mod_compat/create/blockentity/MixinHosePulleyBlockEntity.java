package org.valkyrienskies.mod.mixin.mod_compat.create.blockentity;

import com.simibubi.create.content.fluids.hosePulley.HosePulleyBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.valkyrienskies.mod.compat.create.HoseTarget;

@Mixin(HosePulleyBlockEntity.class)
public class MixinHosePulleyBlockEntity extends KineticBlockEntity {
    @Redirect(
        method = {"lambda$new$0", "onSpeedChanged", "tick", "lazyTick"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below(I)Lnet/minecraft/core/BlockPos;")
    )
    private BlockPos vs$hoseTarget(final BlockPos pos, final int distance) {
        return HoseTarget.resolve(level, worldPosition, pos.below(distance));
    }

    public MixinHosePulleyBlockEntity(BlockEntityType<?> typeIn, BlockPos pos,
        BlockState state) {
        super(typeIn, pos, state);
    }
}
