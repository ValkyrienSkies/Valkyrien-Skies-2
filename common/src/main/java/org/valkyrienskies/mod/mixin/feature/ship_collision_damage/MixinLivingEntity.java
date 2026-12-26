package org.valkyrienskies.mod.mixin.feature.ship_collision_damage;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.util.ShipCollisionDamage;

// Before entity_fall_particles moves the entity into the ship's frame
@Mixin(value = LivingEntity.class, priority = 900)
public abstract class MixinLivingEntity {
    @Shadow
    public abstract boolean hurt(DamageSource source, float amount);

    @Inject(method = "checkFallDamage", at = @At("HEAD"))
    private void vs$fallInShipFrame(final double dy, final boolean onGround, final BlockState state, final BlockPos pos,
        final CallbackInfo ci) {
        if (onGround) ShipCollisionDamage.land((LivingEntity) (Object) this, pos);
    }

    // A strike hurts as flying into a wall, so fall resistance does not spare a mob
    @ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), argsOnly = true)
    private DamageSource vs$strikeSource(final DamageSource source) {
        final LivingEntity self = (LivingEntity) (Object) this;
        return ShipCollisionDamage.strikes(self) ? self.damageSources().flyIntoWall() : source;
    }

    @Inject(method = "calculateFallDamage", at = @At("HEAD"), cancellable = true)
    private void vs$strikeAsFall(final float distance, final float multiplier, final CallbackInfoReturnable<Integer> cir) {
        if (ShipCollisionDamage.strikes((LivingEntity) (Object) this)) cir.setReturnValue(Mth.ceil((distance - 3.0F) * multiplier));
    }

    @ModifyArg(method = "causeFallDamage", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"), index = 1)
    private float vs$strikeDamage(final float amount) {
        return ShipCollisionDamage.strikes((LivingEntity) (Object) this) ? ShipCollisionDamage.damage(amount) : amount;
    }

    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void vs$shipStrike(final DamageSource source, final float amount, final CallbackInfoReturnable<Boolean> cir) {
        if (!ShipCollisionDamage.strikes((LivingEntity) (Object) this) || source.is(DamageTypes.FLY_INTO_WALL)) return;
        cir.setReturnValue(hurt(((LivingEntity) (Object) this).damageSources().flyIntoWall(), ShipCollisionDamage.damage(amount)));
    }
}
