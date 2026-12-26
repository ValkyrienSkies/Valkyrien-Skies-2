package org.valkyrienskies.mod.forge.mixin.compat.mahoutsukai;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.world.ExplosionBlockLookup;

@Pseudo
@Mixin(targets = "stepsword.mahoutsukai.entity.mahoujin.MysticStaffBeamMahoujinEntity", remap = false)
public abstract class MixinMysticStaffBeamMahoujinEntity {
    @Shadow public abstract float getBeamLength();

    @WrapOperation(
        method = "bakuretsu",
        at = @At(value = "INVOKE", target = "Lstepsword/mahoutsukai/util/Utils;toBlockPos(DDD)Lnet/minecraft/core/BlockPos;"),
        require = 0
    )
    private BlockPos vs$beamSample(final double x, final double y, final double z, final Operation<BlockPos> original,
        @Share("blocks") final LocalRef<ExplosionBlockLookup> blocks, @Share("hit") final LocalRef<BlockPos> hit) {
        if (blocks.get() == null) {
            final Entity beam = (Entity) (Object) this;
            blocks.set(new ExplosionBlockLookup(beam.level(), beam.getX(), beam.getY(), beam.getZ(),
                getBeamLength() + 4));
        }
        hit.set(blocks.get().shipBlock(x, y, z));
        return original.call(x, y, z);
    }

    @ModifyExpressionValue(
        method = "bakuretsu",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;", remap = true),
        require = 0
    )
    private BlockState vs$beamBlock(final BlockState state, @Local final LocalRef<BlockPos> candidate,
        @Share("hit") final LocalRef<BlockPos> hit) {
        if (!state.isAir() || hit.get() == null) return state;

        candidate.set(hit.get());
        return ((Entity) (Object) this).level().getBlockState(hit.get());
    }
}
