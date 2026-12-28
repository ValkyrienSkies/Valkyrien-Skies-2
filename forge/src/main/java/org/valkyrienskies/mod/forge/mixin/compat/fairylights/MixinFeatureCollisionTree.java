package org.valkyrienskies.mod.forge.mixin.compat.fairylights;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "me.paulf.fairylights.server.collision.FeatureCollisionTree", remap = false)
public abstract class MixinFeatureCollisionTree {
    @Shadow @Final public AABB[] tree;

    @ModifyArg(method = "intersect*", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/server/collision/FeatureCollisionTree;intersect"), index = 0, require = 0)
    private Vec3 vs$rayOrigin(final Vec3 origin, final Vec3 end, final int node) {
        if (node != 0) return origin;
        return VSGameUtilsKt.toShipRenderCoordinates(Minecraft.getInstance().level, tree[0].getCenter(), origin);
    }

    @ModifyArg(method = "intersect*", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/server/collision/FeatureCollisionTree;intersect"), index = 1, require = 0)
    private Vec3 vs$rayEnd(final Vec3 origin, final Vec3 end, final int node) {
        if (node != 0) return end;
        return VSGameUtilsKt.toShipRenderCoordinates(Minecraft.getInstance().level, tree[0].getCenter(), end);
    }

    @ModifyArg(method = "intersect*", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/server/collision/Intersection;<init>"), index = 0, require = 0)
    private Vec3 vs$worldHit(final Vec3 hit) {
        return VSGameUtilsKt.toWorldRenderCoordinates(Minecraft.getInstance().level, hit);
    }

    @ModifyArg(method = "intersect*", at = @At(value = "INVOKE",
        target = "Lme/paulf/fairylights/server/collision/Intersection;<init>"), index = 1, require = 0)
    private AABB vs$worldHighlight(final AABB bounds) {
        return VSGameUtilsKt.transformRenderAABBToWorld(Minecraft.getInstance().level, bounds);
    }
}
