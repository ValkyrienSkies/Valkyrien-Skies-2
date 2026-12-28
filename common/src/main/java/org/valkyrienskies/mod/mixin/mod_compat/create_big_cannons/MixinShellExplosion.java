package org.valkyrienskies.mod.mixin.mod_compat.create_big_cannons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.world.ExplosionBlockLookup;

@Pseudo
@Mixin(targets = "rbasamoyai.createbigcannons.munitions.ShellExplosion", remap = false)
public abstract class MixinShellExplosion {
    @WrapOperation(method = "<init>*", at = @At(value = "INVOKE", remap = true,
        target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"),
        require = 0)
    private BlockState vs$plumeSurface(final Level level, final BlockPos pos, final Operation<BlockState> original) {
        final BlockState state = original.call(level, pos);
        if (!state.isAir()) return state;
        final Vec3 point = pos.getCenter();
        final ExplosionBlockLookup blocks = new ExplosionBlockLookup(level, point.x, point.y, point.z, 0.5);
        final BlockPos local = blocks.shipBlock(point.x, point.y, point.z);
        return local == null ? state : level.getBlockState(local);
    }
}
