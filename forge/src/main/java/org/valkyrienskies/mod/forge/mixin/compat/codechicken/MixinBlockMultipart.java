package org.valkyrienskies.mod.forge.mixin.compat.codechicken;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LightChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "codechicken.multipart.block.BlockMultipart", remap = false)
public abstract class MixinBlockMultipart {

    @WrapOperation(
        method = "getLightEmission",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockGetter;getExistingBlockEntity("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;"),
        require = 0
    )
    private BlockEntity vs$readLightingChunk(final BlockGetter blocks, final BlockPos pos,
        final Operation<BlockEntity> original) {
        if (blocks instanceof final ServerLevel level && !level.getServer().isSameThread()) {
            final LightChunk chunk = level.getChunkSource().getChunkForLighting(
                SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
            return chunk == null ? null : original.call(chunk, pos);
        }
        return original.call(blocks, pos);
    }
}
