package org.valkyrienskies.mod.mixin.mod_compat.supplementaries;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "net.mehvahdjukaar.supplementaries.common.block.blocks.GlobeBlock", remap = false)
public abstract class MixinGlobeBlock {
    @ModifyVariable(method = "displayCurrentCoordinates", at = @At("HEAD"), argsOnly = true, require = 0)
    private static BlockPos vs$worldPosition(final BlockPos pos, final Level level) {
        return BlockPos.containing(VSGameUtilsKt.toWorldCoordinates(level, pos.getCenter()));
    }
}
