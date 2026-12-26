package org.valkyrienskies.mod.mixin.mod_compat.botania;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.entity.handling.WorldEntityHandler;

@Pseudo
@Mixin(targets = "vazkii.botania.common.item.lens.WarpLens", remap = false)
public abstract class MixinWarpLens {
    @WrapOperation(method = "collideBurst", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;setPos(Lnet/minecraft/world/phys/Vec3;)V", remap = true), require = 0)
    private void vs$warpBurst(final Entity burst, final Vec3 target, final Operation<Void> original) {
        final Ship source = VSGameUtilsKt.getShipManaging(burst);
        if (source == null && !VSGameUtilsKt.isBlockInShipyard(burst.level(), target)) {
            original.call(burst, target);
            return;
        }
        if (source != null) {
            WorldEntityHandler.INSTANCE.moveEntityFromShipyardToWorld(burst, source);
        }
        original.call(burst, VSGameUtilsKt.toWorldCoordinates(burst.level(), target));
        burst.xo = burst.getX();
        burst.yo = burst.getY();
        burst.zo = burst.getZ();
    }
}
