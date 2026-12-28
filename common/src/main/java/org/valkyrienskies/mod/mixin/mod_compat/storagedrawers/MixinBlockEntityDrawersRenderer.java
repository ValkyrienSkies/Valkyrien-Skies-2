package org.valkyrienskies.mod.mixin.mod_compat.storagedrawers;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Position;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.client.renderer.BlockEntityDrawersRenderer", remap = false)
public abstract class MixinBlockEntityDrawersRenderer {

    @ModifyExpressionValue(
        method = "playerBehindBlock",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;blockPosition()Lnet/minecraft/core/BlockPos;", remap = true),
        require = 0
    )
    private BlockPos vs$playerInDrawerSpace(final BlockPos original, final BlockPos drawer) {
        final Minecraft mc = Minecraft.getInstance();
        final Player player = mc.player;
        if (player == null || mc.level == null || !VSGameUtilsKt.isBlockInShipyard(mc.level, drawer)) {
            return original;
        }
        return BlockPos.containing(VSGameUtilsKt.toShipRenderCoordinates(mc.level, Vec3.atCenterOf(drawer), player.position()));
    }

    @WrapOperation(
        method = "*",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D", remap = true),
        require = 0
    )
    private double vs$labelDistance(final BlockPos drawer, final Position player, final Operation<Double> original) {
        final ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !VSGameUtilsKt.isBlockInShipyard(level, drawer)) {
            return original.call(drawer, player);
        }
        final Vec3 center = VSGameUtilsKt.toWorldRenderCoordinates(level, Vec3.atCenterOf(drawer));
        return center.distanceToSqr(player.x(), player.y(), player.z());
    }
}
