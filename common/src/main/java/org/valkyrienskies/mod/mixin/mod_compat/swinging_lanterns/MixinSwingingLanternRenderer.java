package org.valkyrienskies.mod.mixin.mod_compat.swinging_lanterns;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.rilith.swinginglanterns.client.render.SwingingLanternRenderer;
import org.valkyrienskies.mod.compat.swinging_lanterns.VSSwingingLanternsHook;
import dev.rilith.swinginglanterns.client.util.LanternBodyProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Mixin(SwingingLanternRenderer.class)
public class MixinSwingingLanternRenderer {
    @WrapOperation(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/rilith/swinginglanterns/client/render/"
                + "LanternCollisionPhysics;clearMovingFrame(Ldev/rilith/swinginglanterns/"
                + "client/render/LanternCollisionPhysics$State;)V",
            ordinal = 1,
            remap = false
        ),
        require = 0
    )
    private void vs$applyShipMovingFrame(
        @Coerce final Object state, //LanternCollisionPhysics.State is private
        final Operation<Void> original,
        @Local(name = "world") final Level world,
        @Local(name = "pos") final BlockPos pos,
        @Local(name = "renderTimeTicks") final double renderTimeTicks,
        @Local(name = "chainCount") final int chainCount,
        @Local(name = "body") final LanternBodyProfile body,
        @Local(name = "tickDelta") final float tickDelta
    ) {
        if (!VSSwingingLanternsHook.INSTANCE.applyMovingFrame(
            state, world, pos, body, chainCount, renderTimeTicks, tickDelta
        )) {
            original.call(state);
        }
    }
}
