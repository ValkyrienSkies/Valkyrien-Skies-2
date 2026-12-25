package org.valkyrienskies.mod.forge.compat.psi;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

public interface ShipSpellContext {
    Entity vs$getFocalPoint();

    @Nullable
    default BlockHitResult vs$getImpactAt(final BlockPos pos) {
        final Entity focal = vs$getFocalPoint();
        return focal instanceof Projectile projectile && focal.blockPosition().equals(pos)
            ? projectile.vs$getImpact() : null;
    }

    interface Projectile {
        @Nullable
        BlockHitResult vs$getImpact();
    }
}
