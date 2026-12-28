package org.valkyrienskies.mod.mixin.mod_compat.apoli;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.CompatUtil;

@Pseudo
@Mixin(targets = {
    "io.github.apace100.apoli.power.factory.condition.EntityConditions",
    "io.github.apace100.apoli.power.factory.condition.entity.ExposedToSunCondition",
    "io.github.edwinmindcraft.apoli.common.condition.entity.SimpleEntityCondition"
}, remap = false)
public abstract class MixinEntityConditions {
    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;canSeeSky(Lnet/minecraft/core/BlockPos;)Z",
            remap = true),
        require = 0
    )
    private static boolean vs$shipShelter(final Level level, final BlockPos pos, final Operation<Boolean> original) {
        return original.call(level, pos)
            && CompatUtil.INSTANCE.getShipHeightmapHitAboveWorldHeight(level, Heightmap.Types.MOTION_BLOCKING, pos) == null;
    }
}
