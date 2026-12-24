package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.entity.ScryerCamera", remap = false)
public abstract class MixinScryerCamera extends Entity {

    @Unique private Vec3 vs$crystalPosition;

    protected MixinScryerCamera(final EntityType<?> type, final Level level) {
        super(type, level);
    }

    @Inject(
        method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V",
        at = @At("RETURN"),
        require = 0
    )
    private void vs$rememberCrystal(final Level level, final BlockPos pos, final CallbackInfo ci) {
        if (!level.isClientSide && VSGameUtilsKt.isBlockInShipyard(level, pos)) {
            vs$crystalPosition = position();
        }
    }

    @ModifyArg(
        method = {"tick", "m_8119_"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;", remap = true),
        require = 0
    )
    private BlockPos vs$followCrystal(final BlockPos pos) {
        if (vs$crystalPosition == null) {
            return pos;
        }
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level(), vs$crystalPosition);
        if (ship != null) {
            setPos(VSGameUtilsKt.toWorldCoordinates(ship, vs$crystalPosition));
        }
        return BlockPos.containing(vs$crystalPosition);
    }

    @ModifyArg(
        method = "discardCamera",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockEntity("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;", remap = true),
        require = 0
    )
    private BlockPos vs$stopViewingCrystal(final BlockPos pos) {
        return vs$crystalPosition == null ? pos : BlockPos.containing(vs$crystalPosition);
    }

    @ModifyArg(
        method = "discardCamera",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/SectionPos;of(Lnet/minecraft/core/BlockPos;)"
            + "Lnet/minecraft/core/SectionPos;", remap = true),
        require = 0
    )
    private BlockPos vs$releaseCrystalChunks(final BlockPos pos) {
        return vs$crystalPosition == null ? pos : BlockPos.containing(vs$crystalPosition);
    }
}
