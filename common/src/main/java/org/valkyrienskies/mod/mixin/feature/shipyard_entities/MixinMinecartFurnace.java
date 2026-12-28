package org.valkyrienskies.mod.mixin.feature.shipyard_entities;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.MinecartFurnace;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.valkyrienskies.mod.common.CompatUtil;

@Mixin(MinecartFurnace.class)
public abstract class MixinMinecartFurnace {
    @Redirect(method = "interact", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Player;getX()D"))
    private double vs$fuelSourceX(final Player other) {
        return CompatUtil.INSTANCE.toSameSpaceAs(other.level(), other.position(), Entity.class.cast(this).position()).x;
    }

    @Redirect(method = "interact", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Player;getZ()D"))
    private double vs$fuelSourceZ(final Player other) {
        return CompatUtil.INSTANCE.toSameSpaceAs(other.level(), other.position(), Entity.class.cast(this).position()).z;
    }
}
