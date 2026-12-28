package org.valkyrienskies.mod.forge.mixin.compat.mahoutsukai;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.world.ExplosionBlockLookup;

@Pseudo
@Mixin(targets = "stepsword.mahoutsukai.item.spells.mystic.MysticStaff.Bakuretsu", remap = false)
public abstract class MixinBakuretsu {
    @Shadow private float posX;
    @Shadow private float posY;
    @Shadow private float posZ;
    @Shadow private int radius;

    @Inject(method = "explosionA", at = @At("HEAD"), cancellable = true, require = 0)
    private void vs$prepareBlast(final Level level, final Player player, final CallbackInfo ci,
        @Share("blocks") final LocalRef<ExplosionBlockLookup> blocks) {
        if (VSGameUtilsKt.isBlockInShipyard(level, posX, posY, posZ)) {
            final Vec3 world = VSGameUtilsKt.toWorldCoordinates(level, new Vec3(posX, posY, posZ));
            if (VSGameUtilsKt.isBlockInShipyard(level, world)) {
                ci.cancel();
                return;
            }
            posX = (float) world.x;
            posY = (float) world.y;
            posZ = (float) world.z;
        }
        blocks.set(new ExplosionBlockLookup(level, posX, posY, posZ, radius));
    }

    @WrapOperation(
        method = "explosionA",
        at = @At(value = "INVOKE", target = "Lstepsword/mahoutsukai/util/Utils;toBlockPos(FFF)Lnet/minecraft/core/BlockPos;"),
        require = 0
    )
    private BlockPos vs$sampleBlock(final float x, final float y, final float z, final Operation<BlockPos> original,
        @Share("blocks") final LocalRef<ExplosionBlockLookup> blocks) {
        final BlockPos pos = blocks.get().shipBlock(x, y, z);
        return pos != null ? pos : original.call(x, y, z);
    }
}
