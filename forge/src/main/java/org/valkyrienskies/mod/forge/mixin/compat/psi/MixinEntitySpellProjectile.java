package org.valkyrienskies.mod.forge.mixin.compat.psi;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.common.world.MappedShipHit;
import org.valkyrienskies.mod.forge.compat.psi.ShipSpellContext;

@Pseudo
@Mixin(targets = "vazkii.psi.common.entity.EntitySpellProjectile", remap = false)
public abstract class MixinEntitySpellProjectile implements ShipSpellContext.Projectile {
    @Unique private BlockHitResult vs$impact;

    @Override
    @Nullable
    public BlockHitResult vs$getImpact() {
        return vs$impact;
    }

    @WrapOperation(
        method = {"onHit", "m_6532_"},
        at = @At(value = "INVOKE", target = "Lvazkii/psi/common/entity/EntitySpellProjectile;cast()V"),
        require = 0
    )
    private void vs$castOnShip(@Coerce final Object projectile, final Operation<Void> original, final HitResult hit) {
        final BlockHitResult previous = vs$impact;
        vs$impact = hit instanceof MappedShipHit mapped ? mapped.getLocal() : null;
        try {
            original.call(projectile);
        } finally {
            vs$impact = previous;
        }
    }
}
