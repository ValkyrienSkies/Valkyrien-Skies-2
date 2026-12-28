package org.valkyrienskies.mod.mixin.world.level.lighting;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LightEngine.class)
public abstract class MixinLightEngineNullSafeRead {

    @WrapOperation(method = "propagateIncreases", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/lighting/LayerLightSectionStorage;getStoredLevel(J)I"), require = 0)
    private int vs$skipUnloadedLightIncrease(final LayerLightSectionStorage<?> storage, final long pos,
        final Operation<Integer> original) {
        final var layers = ((LayerLightSectionStorageAccessor) storage).vs$getUpdatingSectionData();
        if (layers.getLayer(SectionPos.blockToSection(pos)) == null) return LightEngine.MAX_LEVEL + 1;
        return original.call(storage, pos);
    }

    @WrapMethod(method = "getLightValue(Lnet/minecraft/core/BlockPos;)I")
    private int vs$nullSafeGetLightValue(final BlockPos pos, final Operation<Integer> original) {
        try {
            return original.call(pos);
        } catch (final NullPointerException ignored) {
            return 0;
        }
    }
}
