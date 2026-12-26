package org.valkyrienskies.mod.forge.mixin.compat.mahoutsukai;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "stepsword.mahoutsukai.item.spells.mystic.MysticStaff.MysticStaff", remap = false)
public abstract class MixinMysticStaff {
    @ModifyReturnValue(method = "getTargetBlock", at = @At("RETURN"), require = 0)
    private Vec3 vs$targetInWorld(final Vec3 target, final Player player) {
        return target == null ? null : VSGameUtilsKt.toWorldCoordinates(player.level(), target);
    }
}
