package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.MappedShipHit;

@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.spell.effect.EffectExplosion", remap = false)
public abstract class MixinEffectExplosion {
    @ModifyExpressionValue(method = "onResolve", at = @At(value = "INVOKE",
        target = "Lcom/hollingsworth/arsnouveau/common/spell/effect/EffectExplosion;safelyGetHitPos(Lnet/minecraft/world/phys/HitResult;)Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private Vec3 vs$explosionOrigin(final Vec3 original, @Local(argsOnly = true) final HitResult hit,
        @Local(argsOnly = true) final Level level) {
        if (!(hit instanceof MappedShipHit mapped)) return original;
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level, mapped.getBlockPos());
        return ship == null ? original : VSGameUtilsKt.toWorldCoordinates(ship, mapped.getLocal().getLocation());
    }
}
