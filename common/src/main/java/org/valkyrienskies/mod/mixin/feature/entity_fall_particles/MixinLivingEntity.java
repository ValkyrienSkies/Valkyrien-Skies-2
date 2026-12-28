package org.valkyrienskies.mod.mixin.feature.entity_fall_particles;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalDoubleRef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity extends Entity {
    public MixinLivingEntity(EntityType<?> entityType, Level level) {
        super(entityType, level);
    }

    @ModifyExpressionValue(method = "playBlockFallSound", at = @At(value = "NEW", target = "(III)Lnet/minecraft/core/BlockPos;"))
    private BlockPos vs$landingSoundPosition(final BlockPos original) {
        final BlockPos support = getOnPos();
        return VSGameUtilsKt.isBlockInShipyard(level(), support) ? support : original;
    }

    @ModifyExpressionValue(method = "checkFallDamage", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/LivingEntity;blockPosition()Lnet/minecraft/core/BlockPos;"))
    private BlockPos vs$landingParticlePosition(final BlockPos original, @Local(argsOnly = true) final BlockPos landedOn,
        @Local(ordinal = 1) final LocalDoubleRef x, @Local(ordinal = 2) final LocalDoubleRef y,
        @Local(ordinal = 3) final LocalDoubleRef z) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level(), landedOn);
        if (ship == null) return original;

        final Vector3d local = ship.getWorldToShip().transformPosition(x.get(), y.get(), z.get(), new Vector3d());
        x.set(local.x);
        y.set(local.y);
        z.set(local.z);
        return BlockPos.containing(local.x, local.y, local.z);
    }
}
