package org.valkyrienskies.mod.forge.mixin.compat.vampirism;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "de.teamlapen.vampirism.util.Helper", remap = false)
public abstract class MixinHelper {
    @WrapOperation(
        method = "canBlockSeeSun",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelAccessor;canSeeSky(Lnet/minecraft/core/BlockPos;)Z",
            remap = true),
        require = 0
    )
    private static boolean vs$shipShelter(final LevelAccessor level, final BlockPos pos, final Operation<Boolean> original) {
        return level instanceof Level world ? VSGameUtilsKt.shipAwareCanSeeSky(world, pos) : original.call(level, pos);
    }
}
