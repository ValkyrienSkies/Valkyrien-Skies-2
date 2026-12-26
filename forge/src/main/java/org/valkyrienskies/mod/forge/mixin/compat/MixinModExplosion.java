package org.valkyrienskies.mod.forge.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.world.ExplosionBlockLookup;
import org.valkyrienskies.mod.mixinducks.feature.explosions.ShipExplosion;

@Pseudo
@Mixin(targets = {
    "com.hollingsworth.arsnouveau.api.util.ANExplosion",
    "com.mrcrayfish.guns.world.ProjectileExplosion"
}, remap = false)
public abstract class MixinModExplosion {
    @Unique
    private ExplosionBlockLookup vs$blocks;

    @Inject(method = {"explode", "m_46061_"}, at = @At("HEAD"), require = 0)
    private void vs$prepareExplosion(final CallbackInfo ci) {
        vs$blocks = ((ShipExplosion) this).vs$explosionBlocks();
    }

    @WrapOperation(
        method = {"explode", "m_46061_"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;containing(DDD)Lnet/minecraft/core/BlockPos;",
            remap = true),
        require = 0
    )
    private BlockPos vs$traceBlast(final double x, final double y, final double z, final Operation<BlockPos> original) {
        final BlockPos pos = vs$blocks.shipBlock(x, y, z);
        return pos != null ? pos : original.call(x, y, z);
    }

    @Inject(method = {"explode", "m_46061_"}, at = @At("TAIL"), require = 0)
    private void vs$finishExplosion(final CallbackInfo ci) {
        vs$blocks = null;
        ((ShipExplosion) this).vs$applyBlastForce();
    }
}
