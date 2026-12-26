package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.forge.compat.ars_nouveau.ShipCrystalCamera;

@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.camera.CameraEvents", remap = false)
public abstract class MixinCameraEvents {
    @WrapOperation(
        method = "onPlayerLoggedOut",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockEntity("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;", remap = true),
        require = 0
    )
    private static BlockEntity vs$viewedCrystal(final Level level, final BlockPos pos,
        final Operation<BlockEntity> original, final PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getCamera() instanceof ShipCrystalCamera crystal) {
            return original.call(level, crystal.vs$crystalPos(pos));
        }
        return original.call(level, pos);
    }
}
