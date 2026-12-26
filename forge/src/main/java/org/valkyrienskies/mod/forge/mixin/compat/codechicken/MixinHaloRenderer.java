package org.valkyrienskies.mod.forge.mixin.compat.codechicken;

import codechicken.lib.vec.Matrix4;
import codechicken.lib.vec.Transformation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.joml.Matrix4dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "mrtjp.projectred.core.client.HaloRenderer", remap = false)
public abstract class MixinHaloRenderer {
    @ModifyArg(
        method = "addLight",
        at = @At(value = "INVOKE", target = "Lmrtjp/projectred/core/client/HaloRenderer;addLight("
            + "Lcodechicken/lib/vec/Transformation;Lcodechicken/lib/vec/Cuboid6;I)V"),
        index = 0,
        require = 0
    )
    private static Transformation vs$lamp(final Transformation original, @Local(argsOnly = true) final BlockPos pos) {
        return vs$lightTransform(original, pos);
    }

    @ModifyArg(
        method = "addMultiLight",
        at = @At(value = "INVOKE", target = "Lmrtjp/projectred/core/client/HaloRenderer;addMultiLight("
            + "Lcodechicken/lib/vec/Transformation;Lcodechicken/lib/vec/Cuboid6;[B)V"),
        index = 0,
        require = 0
    )
    private static Transformation vs$smartLamp(final Transformation original, @Local(argsOnly = true) final BlockPos pos) {
        return vs$lightTransform(original, pos);
    }

    @Unique
    private static Transformation vs$lightTransform(final Transformation original, final BlockPos pos) {
        final ClientShip ship = VSGameUtilsKt.getLoadedShipManagingPos(Minecraft.getInstance().level, pos);
        if (ship == null) return original;
        final Matrix4dc m = ship.getRenderTransform().getShipToWorld();
        return new Matrix4(
            m.m00(), m.m10(), m.m20(), m.m30(),
            m.m01(), m.m11(), m.m21(), m.m31(),
            m.m02(), m.m12(), m.m22(), m.m32(),
            m.m03(), m.m13(), m.m23(), m.m33()
        ).translate(pos);
    }
}
