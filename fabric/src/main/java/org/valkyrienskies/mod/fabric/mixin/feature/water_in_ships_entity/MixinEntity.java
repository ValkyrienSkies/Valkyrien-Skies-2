package org.valkyrienskies.mod.fabric.mixin.feature.water_in_ships_entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.fluid.ShipFluidInteraction;

@Mixin(Entity.class)
public abstract class MixinEntity {

    @Shadow
    public Level level;
    @Shadow
    private AABB bb;

    @Shadow
    public abstract double getEyeY();

    @Shadow
    public abstract double getX();

    @Shadow
    public abstract double getZ();

    @Unique
    private boolean isShipWater = false;

    @Shadow
    protected Object2DoubleMap<TagKey<Fluid>> fluidHeight;
    @Shadow
    public abstract boolean touchingUnloadedChunk();
    @Shadow public abstract Vec3 getDeltaMovement();
    @Shadow public abstract void setDeltaMovement(Vec3 movement);
    @Shadow public abstract boolean isPushedByFluid();
    @Unique
    private ShipFluidInteraction.VolumeQuery vs$fluidQuery;
    @Unique
    private boolean vs$hasWorldHeight;
    @Unique
    private float vs$worldHeight;

    @WrapMethod(method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z")
    private boolean vs$mergeRetainedFluid(final TagKey<Fluid> tag, final double motionScale,
        final Operation<Boolean> original) {
        if (!ShipFluidInteraction.hasShips(level) || touchingUnloadedChunk()) return original.call(tag, motionScale);
        final ShipFluidInteraction.VolumeQuery previous = vs$fluidQuery;
        vs$fluidQuery = ShipFluidInteraction.prepareVolume(level, bb.deflate(0.001));
        try {
            final Vec3 before = getDeltaMovement();
            final boolean worldFluid = original.call(tag, motionScale);
            if (isPushedByFluid()) {
                setDeltaMovement(vs$fluidQuery.currentMovement(before, getDeltaMovement(), fluid -> fluid.is(tag),
                    fluid -> motionScale, (Object) this instanceof Player));
            }
            final double retainedDepth = vs$fluidQuery.retainedDepth(tag);
            if (retainedDepth > 0) fluidHeight.put(tag, Math.max(fluidHeight.getDouble(tag), retainedDepth));
            return worldFluid || retainedDepth > 0;
        } finally {
            vs$fluidQuery = previous;
            vs$hasWorldHeight = false;
        }
    }

    /**
     * Correctness relies on vanilla querying getFluidState before
     * getHeight/getFlow within each scanned cell: getFluidState sets these, the
     * other two read them. Null = current cell is world fluid, not ship fluid.
     */
    @WrapOperation(
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"),
        method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z"
    )
    private FluidState valkyrienskies$pushFluidState(final Level lvl, final BlockPos pos,
        final Operation<FluidState> original) {
        vs$hasWorldHeight = false;

        final FluidState world = original.call(lvl, pos);
        if (!world.isEmpty() && vs$fluidQuery != null && vs$fluidQuery.hasDomains()) {
            vs$worldHeight = vs$fluidQuery.worldHeight(pos, world.getHeight(lvl, pos));
            if (!Float.isFinite(vs$worldHeight)) return Fluids.EMPTY.defaultFluidState();
            vs$hasWorldHeight = true;
        }
        return world;
    }

    @WrapOperation(
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;getHeight(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"),
        method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z"
    )
    private float valkyrienskies$pushHeight(final FluidState instance, final BlockGetter bg, final BlockPos pos,
        final Operation<Float> original) {
        if (vs$hasWorldHeight) return vs$worldHeight;
        return original.call(instance, bg, pos);
    }

    @WrapOperation(
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"),
        method = "updateFluidOnEyes"
    )
    private FluidState getFluidStateRedirect(final Level level, final BlockPos blockPos,
        final Operation<FluidState> getFluidState) {
        final ShipFluidInteraction.PointSample sample = ShipFluidInteraction.samplePoint(
            level, new Vec3(getX(), getEyeY(), getZ()));
        isShipWater = sample.flooded();
        if (!sample.insideDomain()) return getFluidState.call(level, blockPos);
        return isShipWater ? sample.fluid().defaultFluidState() : Fluids.EMPTY.defaultFluidState();
    }

    @WrapOperation(
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;getHeight(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"),
        method = "updateFluidOnEyes"
    )
    private float fluidHeightOverride(final FluidState instance, final BlockGetter arg, final BlockPos arg2,
        final Operation<Float> getHeight) {
        if (isShipWater) return Float.POSITIVE_INFINITY;
        return getHeight.call(instance, arg, arg2);
    }

}
