package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.forge.compat.ars_nouveau.ShipCrystalCamera;

@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.camera.CameraController", remap = false)
public abstract class MixinCameraController {
    @Inject(method = "onClientTick", at = @At("HEAD"), require = 0)
    private static void vs$restoreView(final CallbackInfo ci) {
        final Entity camera = Minecraft.getInstance().getCameraEntity();
        if (camera instanceof ShipCrystalCamera crystal) {
            final Vec2 view = crystal.vs$view();
            if (view == null) return;
            camera.setYRot(view.y);
            camera.setXRot(view.x);
        }
    }

    @Inject(method = "onClientTick", at = @At("RETURN"), require = 0)
    private static void vs$saveView(final CallbackInfo ci) {
        if (Minecraft.getInstance().getCameraEntity() instanceof ShipCrystalCamera crystal && crystal.vs$view() != null) {
            crystal.vs$saveView();
        }
    }

    @WrapOperation(
        method = "moveViewHorizontally",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;", remap = true),
        require = 0
    )
    private static BlockState vs$crystalState(final Level level, final BlockPos pos, final Operation<BlockState> original,
        @Coerce final Entity camera) {
        return original.call(level, camera instanceof ShipCrystalCamera crystal ? crystal.vs$crystalPos(pos) : pos);
    }
}
