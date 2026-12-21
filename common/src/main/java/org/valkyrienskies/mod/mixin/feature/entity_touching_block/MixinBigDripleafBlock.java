package org.valkyrienskies.mod.mixin.feature.entity_touching_block;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.CompatUtil;

@Mixin(BigDripleafBlock.class)
public class MixinBigDripleafBlock {
    @ModifyExpressionValue(
        method = "canEntityTilt",
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;position()Lnet/minecraft/world/phys/Vec3;")
    )
    private static Vec3 useShipPosition(final Vec3 position, @Local(argsOnly = true) final BlockPos pos,
        @Local(argsOnly = true) final Entity entity) {
        return CompatUtil.INSTANCE.toSameSpaceAs(entity.level(), position, pos);
    }
}
