package org.valkyrienskies.mod.mixin.feature.falling_block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VS2ChunkAllocator;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.common.util.FallingBlockSupport;

// A turning ship tilts its blocks without a block update, so ship chunks random-tick falling blocks to let unsupported ones fall
// Not a perfect parity solution, but a perfect parity solution would be expensive for little gain
@Mixin(ServerLevel.class)
public abstract class MixinServerLevel {
    @WrapOperation(
        method = "tickChunk",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;isRandomlyTicking()Z")
    )
    private boolean vs$shipSectionTicks(final LevelChunkSection section, final Operation<Boolean> original,
        final LevelChunk chunk) {
        return original.call(section) || (vs$shouldTickFallingBlocks(chunk) &&
            section.maybeHas(state -> FallingBlockSupport.INSTANCE.fallsOnShip(state.getBlock())));
    }

    @WrapOperation(
        method = "tickChunk",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isRandomlyTicking()Z")
    )
    private boolean vs$shipBlockTicks(final BlockState state, final Operation<Boolean> original,
        final LevelChunk chunk) {
        return original.call(state) || (vs$shouldTickFallingBlocks(chunk) &&
            FallingBlockSupport.INSTANCE.fallsOnShip(state.getBlock()));
    }

    @Unique
    private static boolean vs$shouldTickFallingBlocks(final LevelChunk chunk) {
        return VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(chunk.getPos().x, chunk.getPos().z)
            && VSGameConfig.SERVER.getShipInteractions().getShipFallingBlockTicks();
    }
}
