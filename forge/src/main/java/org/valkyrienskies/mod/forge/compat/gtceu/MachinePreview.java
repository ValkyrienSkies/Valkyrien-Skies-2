package org.valkyrienskies.mod.forge.compat.gtceu;

import com.lowdragmc.lowdraglib.utils.TrackedDummyWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

public final class MachinePreview extends TrackedDummyWorld {
    private final BlockPos origin;

    public MachinePreview(final Level level, final BlockPos origin) {
        super(level);
        this.origin = origin;
    }

    @Override
    public BlockState getBlockState(final BlockPos pos) {
        return super.getBlockState(pos.offset(origin));
    }

    @Override
    @Nullable
    public BlockEntity getBlockEntity(final BlockPos pos) {
        return super.getBlockEntity(pos.offset(origin));
    }

    @Override
    public FluidState getFluidState(final BlockPos pos) {
        return super.getFluidState(pos.offset(origin));
    }

    @Override
    public int getBlockTint(final BlockPos pos, final ColorResolver resolver) {
        return super.getBlockTint(pos.offset(origin), resolver);
    }

    @Override
    public Holder<Biome> getBiome(final BlockPos pos) {
        return super.getBiome(pos.offset(origin));
    }
}
