package org.valkyrienskies.mod.mixin.mod_compat.vista;

import net.mehvahdjukaar.ml_classes.IOneUserInteractable;
import net.mehvahdjukaar.vista.common.view_finder.ViewFinderBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(ViewFinderBlockEntity.class)
public abstract class ViewFinderBlockEntityMixin implements IOneUserInteractable {
    @Override
    public boolean isCloseEnoughToUse(final Entity entity, final BlockPos pos) {
        final double reach = entity instanceof Player ? 12.5 : 8.0;
        final AABB bounds = new AABB(pos);
        final Vec3 eye = VSGameUtilsKt.toWorldCoordinates(entity.level(), entity.getEyePosition());
        return VSGameUtilsKt.transformAabbToWorld(entity.level(), bounds).distanceToSqr(eye) < reach * reach;
    }
}
