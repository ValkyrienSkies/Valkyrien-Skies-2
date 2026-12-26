package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.jellysquid.mods.sodium.client.gl.arena.GlBufferArena;
import me.jellysquid.mods.sodium.client.gl.arena.staging.StagingBuffer;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.compat.sodium.ShipRegionArenas;

/**
 * Gives ship regions the vertex buffer they share, and starts Embeddium's index arenas small for them; see
 * {@link ShipRegionArenas}.
 */
@Mixin(value = RenderRegion.DeviceResources.class, remap = false)
public abstract class MixinRenderRegionDeviceResources {
    // The first arena the constructor makes is the vertices', on Sodium and Embeddium alike; the second, Embeddium's only,
    // is the indices'.
    @WrapOperation(method = "<init>", at = @At(value = "NEW",
        target = "(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;IILme/jellysquid/mods/sodium/client/gl/arena/staging/StagingBuffer;)Lme/jellysquid/mods/sodium/client/gl/arena/GlBufferArena;",
        ordinal = 0), require = 1)
    private GlBufferArena vs$shareShipVertices(final CommandList commandList, final int capacity, final int stride,
        final StagingBuffer staging, final Operation<GlBufferArena> original) {
        if (!ShipRegionArenas.isCreatingShipRegion()) return original.call(commandList, capacity, stride, staging);
        return ShipRegionArenas.shared(staging, () -> original.call(commandList, capacity, stride, staging));
    }

    @WrapOperation(method = "<init>", at = @At(value = "NEW",
        target = "(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;IILme/jellysquid/mods/sodium/client/gl/arena/staging/StagingBuffer;)Lme/jellysquid/mods/sodium/client/gl/arena/GlBufferArena;",
        ordinal = 1), require = 0)
    private GlBufferArena vs$smallShipIndices(final CommandList commandList, final int capacity, final int stride,
        final StagingBuffer staging, final Operation<GlBufferArena> original) {
        return original.call(commandList, ShipRegionArenas.initialCapacity(capacity), stride, staging);
    }

    /** A region that goes takes its own segments out of the shared buffer first (RenderRegion.delete); the buffer stays. */
    @WrapWithCondition(method = "delete", at = @At(value = "INVOKE",
        target = "Lme/jellysquid/mods/sodium/client/gl/arena/GlBufferArena;delete(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;)V"))
    private boolean vs$keepSharedVertices(final GlBufferArena arena, final CommandList commandList) {
        return !ShipRegionArenas.isShared(arena);
    }
}
