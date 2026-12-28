package org.valkyrienskies.mod.common.render.batched;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.config.VSGameConfig;

public final class ShipShadeRemovingGetter implements BlockAndTintGetter {

    private ClientLevel level;
    private ClientShip ship;
    private ShipBiomeTintCache biomeTints;
    private LevelChunk[] chunks;

    public ShipShadeRemovingGetter forLevel(final ClientLevel level) {
        this.level = level;
        this.ship = null;
        this.biomeTints = null;
        this.chunks = null;
        return this;
    }

    ShipShadeRemovingGetter forShip(final ClientLevel level, final ClientShip ship, final ShipBiomeTintCache tints) {
        forLevel(level);
        this.ship = ship;
        this.biomeTints = tints;
        this.chunks = new LevelChunk[16];
        return this;
    }

    @Override
    public float getShade(final Direction direction, final boolean shade) {
        return shipShade(level, direction, shade);
    }

    static float shipShade(final ClientLevel level, final Direction direction, final boolean shade) {
        return VSGameConfig.CLIENT.getBetterVanillaShipShading() ? 1.0f : level.getShade(direction, shade);
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return level.getLightEngine();
    }

    @Override
    public int getBlockTint(final BlockPos blockPos, final ColorResolver colorResolver) {
        if (biomeTints != null && VSGameConfig.CLIENT.getDynamicShipBiomeTinting()) {
            return biomeTints.sample(level, ship, blockPos, colorResolver);
        }
        return level.getBlockTint(blockPos, colorResolver);
    }

    @Override
    public BlockEntity getBlockEntity(final BlockPos blockPos) {
        return level.getBlockEntity(blockPos);
    }

    private LevelChunk findChunk(final BlockPos pos) {
        final int x = pos.getX() >> 4;
        final int z = pos.getZ() >> 4;
        final int index = (x & 3) | ((z & 3) << 2);
        final LevelChunk cached = chunks[index];
        if (cached != null && cached.getPos().x == x && cached.getPos().z == z) return cached;
        final LevelChunk chunk = level.getChunk(x, z);
        chunks[index] = chunk;
        return chunk;
    }

    @Override
    public BlockState getBlockState(final BlockPos blockPos) {
        if (chunks == null || level.isOutsideBuildHeight(blockPos.getY())) return level.getBlockState(blockPos);
        return findChunk(blockPos).getBlockState(blockPos);
    }

    @Override
    public FluidState getFluidState(final BlockPos blockPos) {
        if (chunks == null || level.isOutsideBuildHeight(blockPos.getY())) return level.getFluidState(blockPos);
        return findChunk(blockPos).getFluidState(blockPos);
    }

    @Override
    public int getHeight() {
        return level.getHeight();
    }

    @Override
    public int getMinBuildHeight() {
        return level.getMinBuildHeight();
    }
}
