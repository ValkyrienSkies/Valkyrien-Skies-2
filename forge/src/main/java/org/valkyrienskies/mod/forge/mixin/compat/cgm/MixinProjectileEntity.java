package org.valkyrienskies.mod.forge.mixin.compat.cgm;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.util.function.Predicate;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Pseudo
@Mixin(targets = "com.mrcrayfish.guns.entity.ProjectileEntity", remap = false)
public abstract class MixinProjectileEntity {
    @ModifyReturnValue(method = "rayTraceBlocks", at = @At("RETURN"), require = 0)
    private static BlockHitResult vs$traceShips(final BlockHitResult hit, final Level level,
        final ClipContext context, final Predicate<BlockState> skip) {
        return RaycastUtilsKt.clipShipBlocks(level, context, hit, skip);
    }
}
