package org.valkyrienskies.mod.forge.mixin.feature.water_in_ships_entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.function.Predicate;
import net.minecraftforge.fluids.FluidType;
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

    @Shadow
    protected Object2DoubleMap<FluidType> forgeFluidTypeHeight;

    @Unique
    private boolean isShipWater = false;

    @Shadow
    public abstract boolean touchingUnloadedChunk();
    @Shadow public abstract Vec3 getDeltaMovement();
    @Shadow public abstract void setDeltaMovement(Vec3 movement);
    @Unique
    private ShipFluidInteraction.VolumeQuery vs$fluidQuery;
    @Unique
    private boolean vs$hasWorldHeight;
    @Unique
    private float vs$worldHeight;

    @WrapMethod(method = "updateFluidHeightAndDoFluidPushing(Ljava/util/function/Predicate;)V", remap = false)
    private void vs$mergeRetainedFluid(final Predicate<FluidState> predicate, final Operation<Void> original) {
        if (!ShipFluidInteraction.hasShips(level) || touchingUnloadedChunk()) { original.call(predicate); return; }
        final ShipFluidInteraction.VolumeQuery previous = vs$fluidQuery;
        vs$fluidQuery = ShipFluidInteraction.prepareVolume(level, bb.deflate(0.001));
        try {
            final Vec3 before = getDeltaMovement();
            original.call(predicate);
            setDeltaMovement(vs$fluidQuery.currentMovement(before, getDeltaMovement(), predicate, fluid -> {
                final Entity entity = (Entity) (Object) this;
                return entity.isPushedByFluid(fluid.getFluidType()) ? entity.getFluidMotionScale(fluid.getFluidType()) : 0;
            }, (Object) this instanceof Player));
            vs$fluidQuery.forEachRetained((fluid, depth) -> {
                if (predicate.test(fluid)) {
                    final FluidType type = fluid.getFluidType();
                    if (!type.isAir()) forgeFluidTypeHeight.put(type,
                        Math.max(forgeFluidTypeHeight.getDouble(type), depth));
                }
            });
        } finally {
            vs$fluidQuery = previous;
            vs$hasWorldHeight = false;
        }
    }

    /**
     * Correctness relies on the method querying getFluidState before
     * getHeight/getFlow within each scanned cell: getFluidState sets these, the
     * other two read them. Null = current cell is world fluid, not ship fluid.
     */
    @WrapOperation(
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"),
        method = "updateFluidHeightAndDoFluidPushing(Ljava/util/function/Predicate;)V"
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
        method = "updateFluidHeightAndDoFluidPushing(Ljava/util/function/Predicate;)V"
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
