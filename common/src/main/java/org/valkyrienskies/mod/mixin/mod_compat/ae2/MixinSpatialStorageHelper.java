package org.valkyrienskies.mod.mixin.mod_compat.ae2;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.util.VSServerLevel;

@Pseudo
@Mixin(targets = "appeng.spatial.SpatialStorageHelper", remap = false)
public abstract class MixinSpatialStorageHelper {
    @Inject(method = "swapRegions", at = @At(value = "INVOKE",
        target = "Lappeng/spatial/CachedPlane;swap(Lappeng/spatial/CachedPlane;)V", shift = At.Shift.AFTER), require = 0)
    private void vs$refreshTerrain(final ServerLevel first, final int x, final int y, final int z,
        final ServerLevel second, final int otherX, final int otherY, final int otherZ,
        final int dx, final int dy, final int dz, final CallbackInfo ci) {
        final BlockPos from = new BlockPos(x, y, z);
        final BlockPos to = new BlockPos(otherX, otherY, otherZ);
        ((VSServerLevel) first).queueTerrainRefresh(from, from.offset(dx, dy, dz));
        ((VSServerLevel) second).queueTerrainRefresh(to, to.offset(dx, dy, dz));
    }
}
