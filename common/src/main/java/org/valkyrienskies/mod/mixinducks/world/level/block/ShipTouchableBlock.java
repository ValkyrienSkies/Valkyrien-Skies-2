package org.valkyrienskies.mod.mixinducks.world.level.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** A block that reacts to airborne entities touching it on a ship from outside its block space, like honey. */
public interface ShipTouchableBlock {
    void vs$touchedOnShip(BlockState state, Level level, BlockPos pos, Entity entity);
}
