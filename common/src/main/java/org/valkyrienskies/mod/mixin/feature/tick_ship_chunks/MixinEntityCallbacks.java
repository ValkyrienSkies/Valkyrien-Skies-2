package org.valkyrienskies.mod.mixin.feature.tick_ship_chunks;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.world.ChunkManagement;

@Mixin(ServerLevel.EntityCallbacks.class)
public class MixinEntityCallbacks {

    @Inject(method = {"onTrackingStart", "onTickingEnd"}, at = @At("TAIL"))
    private void forceShipChunkOnlyColumnHolding(final Entity entity, final CallbackInfo ci) {
        if (!entity.isRemoved()) {
            ChunkManagement.INSTANCE.forceShipChunkOnlyColumnHolding(entity);
        }
    }
}
