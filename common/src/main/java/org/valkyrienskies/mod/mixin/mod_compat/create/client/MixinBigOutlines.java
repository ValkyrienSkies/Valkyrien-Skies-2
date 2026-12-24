package org.valkyrienskies.mod.mixin.mod_compat.create.client;

import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.foundation.block.BigOutlines;
import com.simibubi.create.foundation.utility.RaycastHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.world.RaycastUtilsKt;

@Mixin(value = BigOutlines.class, remap = false)
public abstract class MixinBigOutlines {
    @Shadow
    static BlockHitResult result;

    @Shadow(aliases = "lambda$pick$0")
    private static boolean pickAt(Minecraft mc, Vec3 start, Vec3 end, double maxDistanceSquared, BlockPos pos) {
        throw new AssertionError();
    }

    @Inject(method = "pick", at = @At("TAIL"))
    private static void vs$pickShipOutlines(final CallbackInfo ci, @Local final Minecraft mc,
        @Local(ordinal = 0) final Vec3 from, @Local(ordinal = 1) final Vec3 to) {
        final BlockHitResult worldOutline = result;
        try {
            final BlockHitResult hit = RaycastUtilsKt.clipShipOutlines(mc.level, from, to, mc.hitResult, (start, end) -> {
                result = null;
                RaycastHelper.rayTraceUntil(start, end, pos -> pickAt(mc, start, end, Double.MAX_VALUE, pos));
                return result;
            });
            if (hit != null) mc.hitResult = hit;
        } finally {
            result = worldOutline;
        }
    }
}
