package org.valkyrienskies.mod.forge.mixin.compat.ars_nouveau;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;
import org.valkyrienskies.mod.forge.compat.ars_nouveau.ShipCrystalCamera;

@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.entity.ScryerCamera", remap = false)
public abstract class MixinScryerCamera extends Entity implements ShipCrystalCamera {
    @Unique private static final EntityDataAccessor<Optional<BlockPos>> VS_CRYSTAL =
        SynchedEntityData.defineId(MixinScryerCamera.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);

    @Unique private Vec3 vs$crystalPosition;
    @Unique private Vec2 vs$view;

    @Shadow public abstract boolean isCameraDown();

    @Shadow private void setInitialPitchYaw() {
        throw new AssertionError();
    }

    protected MixinScryerCamera(final EntityType<?> type, final Level level) {
        super(type, level);
    }

    @Inject(method = {"defineSynchedData", "m_8097_"}, at = @At("RETURN"), require = 0)
    private void vs$defineCrystal(final CallbackInfo ci) {
        getEntityData().define(VS_CRYSTAL, Optional.empty());
    }

    @Override
    public BlockPos vs$crystalPos(final BlockPos fallback) {
        return getEntityData().get(VS_CRYSTAL).orElse(fallback);
    }

    @Inject(
        method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V",
        at = @At("RETURN"),
        require = 0
    )
    private void vs$rememberCrystal(final Level level, final BlockPos pos, final CallbackInfo ci) {
        if (!level.isClientSide && VSGameUtilsKt.isBlockInShipyard(level, pos)) {
            vs$crystalPosition = position();
            getEntityData().set(VS_CRYSTAL, Optional.of(pos.immutable()));
        }
    }

    @Inject(method = {"tick", "m_8119_"}, at = @At("HEAD"), require = 0)
    private void vs$followClientCrystal(final CallbackInfo ci) {
        if (!level().isClientSide) return;
        final BlockPos pos = getEntityData().get(VS_CRYSTAL).orElse(null);
        if (pos == null) return;
        if (vs$view == null) {
            if (!level().getBlockState(pos).hasProperty(BlockStateProperties.FACING)) return;
            final Vec3 center = Vec3.atCenterOf(pos);
            vs$crystalPosition = isCameraDown() ? center.add(0.0, 0.25, 0.0) : center;
            setRot(0.0F, 0.0F);
            setInitialPitchYaw();
            vs$saveView();
        }
        vs$trackCrystal(vs$crystalPosition);
    }

    @Override
    public @Nullable Vec3 vs$crystalCenter() {
        return vs$crystalPosition;
    }

    @Override
    public @Nullable Vec2 vs$view() {
        return vs$view;
    }

    @Override
    public void vs$saveView() {
        vs$view = getRotationVector();
    }

    @ModifyArg(
        method = {"tick", "m_8119_", "setInitialPitchYaw"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;", remap = true),
        require = 0
    )
    private BlockPos vs$followCrystal(final BlockPos pos) {
        if (vs$crystalPosition == null || level().isClientSide) {
            return vs$crystalPos(pos);
        }
        vs$trackCrystal(vs$crystalPosition);
        return BlockPos.containing(vs$crystalPosition);
    }

    @Unique
    private void vs$trackCrystal(final Vec3 point) {
        final Ship ship = VSGameUtilsKt.getShipManagingPos(level(), point);
        if (ship != null) {
            setPos(VSGameUtilsKt.toWorldCoordinates(ship, point));
            ((IEntityDraggingInformationProvider) this).vs$dragImmediately(ship);
        }
    }

    @ModifyArg(
        method = {"discardCamera", "isCameraDown"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockEntity("
            + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;", remap = true),
        require = 0
    )
    private BlockPos vs$lookupCrystal(final BlockPos pos) {
        return vs$crystalPos(pos);
    }

    @ModifyArg(
        method = "discardCamera",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/core/SectionPos;of(Lnet/minecraft/core/BlockPos;)"
            + "Lnet/minecraft/core/SectionPos;", remap = true),
        require = 0
    )
    private BlockPos vs$releaseCrystalChunks(final BlockPos pos) {
        return vs$crystalPos(pos);
    }
}
