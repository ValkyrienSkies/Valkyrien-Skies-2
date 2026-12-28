package org.valkyrienskies.mod.forge.compat.ars_nouveau;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public interface ShipCrystalCamera {
    BlockPos vs$crystalPos(BlockPos fallback);

    @Nullable Vec3 vs$crystalCenter();

    @Nullable Vec2 vs$view();

    void vs$saveView();
}
