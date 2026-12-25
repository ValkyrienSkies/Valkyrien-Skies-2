package org.valkyrienskies.mod.forge.mixin.compat.gtceu;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.forge.compat.gtceu.MachinePreview;

@Pseudo
@Mixin(targets = "com.gregtechceu.gtceu.api.gui.widget.directional.CombinedDirectionalConfigurator", remap = false)
public abstract class MixinCombinedDirectionalConfigurator {
    @Unique private BlockPos vs$origin;

    @Unique private Level vs$preview;

    @ModifyExpressionValue(
        method = "createSceneWidget",
        at = @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/api/machine/MetaMachine;getLevel()"
            + "Lnet/minecraft/world/level/Level;"),
        require = 0
    )
    private Level vs$machinePreview(final Level level, @Local final LocalRef<BlockPos> pos) {
        vs$origin = VSGameUtilsKt.isBlockInShipyard(level, pos.get()) ? pos.get().immutable() : null;
        if (vs$origin == null) return level;
        pos.set(BlockPos.ZERO);
        if (!level.isClientSide) return level;
        vs$preview = new MachinePreview(level, vs$origin);
        return vs$preview;
    }

    @ModifyExpressionValue(
        method = {"mouseClicked", "renderOverlays"},
        at = @At(value = "INVOKE", target = "Lcom/gregtechceu/gtceu/api/machine/MetaMachine;getPos()"
            + "Lnet/minecraft/core/BlockPos;"),
        require = 0
    )
    private BlockPos vs$previewPosition(final BlockPos pos) {
        return vs$origin == null ? pos : pos.subtract(vs$origin);
    }

    @ModifyVariable(method = "onSideSelected", at = @At("HEAD"), argsOnly = true, require = 0)
    private BlockPos vs$machinePosition(final BlockPos pos) {
        return vs$origin == null ? pos : pos.offset(vs$origin);
    }
}
