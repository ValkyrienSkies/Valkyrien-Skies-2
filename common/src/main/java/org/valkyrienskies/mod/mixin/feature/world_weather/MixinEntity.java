package org.valkyrienskies.mod.mixin.feature.world_weather;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.CompatUtil;

@Mixin(Entity.class)
public abstract class MixinEntity {
    @ModifyReturnValue(method = "isInRain", at = @At("RETURN"))
    private boolean vs$checkShipShelter(final boolean raining) {
        if (!raining) return false;
        final Entity entity = (Entity) (Object) this;
        final BlockPos head = BlockPos.containing(entity.getX(), entity.getBoundingBox().maxY, entity.getZ());
        return CompatUtil.INSTANCE.getShipHeightmapHitAboveWorldHeight(
            entity.level(), Heightmap.Types.MOTION_BLOCKING, head) == null;
    }
}
