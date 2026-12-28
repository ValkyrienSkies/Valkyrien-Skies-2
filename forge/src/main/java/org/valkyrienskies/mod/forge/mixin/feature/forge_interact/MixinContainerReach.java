package org.valkyrienskies.mod.forge.mixin.feature.forge_interact;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.valkyrienskies.mod.forge.common.ContainerReach;

@Mixin(Container.class)
public interface MixinContainerReach {
    @Overwrite(remap = false)
    static boolean stillValidBlockEntity(final BlockEntity block, final Player player, final double reach) {
        return ContainerReach.stillValid(block, player, reach);
    }
}
