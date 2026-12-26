package org.valkyrienskies.mod.mixin.feature.seamless_copy;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.assembly.SeamlessChunksManager;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class MixinBlockStateBase {
    @ModifyVariable(method = {"getSeed", "getOffset"}, at = @At("HEAD"), argsOnly = true)
    private BlockPos vs$modelPosition(final BlockPos pos) {
        final SeamlessChunksManager chunks = SeamlessChunksManager.get();
        return chunks == null ? pos : chunks.modelPosition(pos);
    }
}
