package org.valkyrienskies.mod.forge.mixin.compat.vampirism;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.CompatUtil;

@Pseudo
@Mixin(targets = "de.teamlapen.vampirism.util.Helper", remap = false)
public abstract class MixinHelper {
    @ModifyReturnValue(method = "canBlockSeeSun", at = @At("RETURN"), require = 0)
    private static boolean vs$shipShelter(final boolean visible, final LevelAccessor level, final BlockPos pos) {
        return visible && (!(level instanceof Level world)
            || CompatUtil.INSTANCE.getShipHeightmapHitAboveWorldHeight(world, Heightmap.Types.MOTION_BLOCKING, pos) == null);
    }
}
