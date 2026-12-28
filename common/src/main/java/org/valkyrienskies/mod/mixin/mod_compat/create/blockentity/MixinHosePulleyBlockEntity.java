package org.valkyrienskies.mod.mixin.mod_compat.create.blockentity;

import com.simibubi.create.content.fluids.hosePulley.HosePulleyBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollOptionBehaviour;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.compat.create.HosePulleyMode;
import org.valkyrienskies.mod.compat.create.HoseTarget;

@Mixin(HosePulleyBlockEntity.class)
public class MixinHosePulleyBlockEntity extends KineticBlockEntity implements HosePulleyMode.Provider {
    @Unique
    private ScrollOptionBehaviour<HosePulleyMode> vs$mode;

    @Override
    public HosePulleyMode vs$getHoseMode() {
        return vs$mode != null && vs$mode.isActive() ? vs$mode.get() : HosePulleyMode.AUTOMATIC;
    }

    @Inject(method = "addBehaviours", at = @At("RETURN"), remap = false)
    private void vs$addHoseMode(final List<BlockEntityBehaviour> behaviours, final CallbackInfo ci) {
        vs$mode = HosePulleyMode.create((HosePulleyBlockEntity) (Object) this);
        vs$mode.onlyActiveWhen(() -> level != null && VSGameUtilsKt.isBlockInShipyard(level, worldPosition));
        behaviours.add(vs$mode);
    }

    @Redirect(
        method = "lambda$new$0",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below(I)Lnet/minecraft/core/BlockPos;")
    )
    private BlockPos vs$fluidTarget(final BlockPos pos, final int distance) {
        return vs$getHoseMode().resolve(level, worldPosition, pos.below(distance));
    }

    @Redirect(
        method = {"onSpeedChanged", "tick", "lazyTick"},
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
