package org.valkyrienskies.mod.mixin.mod_compat.create;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.AllContraptionTypes;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.bearing.BearingContraption;
import com.simibubi.create.content.contraptions.bearing.ClockworkContraption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.impl.config.VSCoreConfig;
import org.valkyrienskies.mod.compat.create.ContraptionSegmentHelper;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.mixinducks.mod_compat.create.MixinContraptionDuck;

@Mixin(Contraption.class)
public class MixinContraption implements MixinContraptionDuck {
    @Unique
    private static final String vs$splitKey = "VSDeferredSplitShips";

    @Unique
    private long[] vs$splitSources;

    @Shadow
    public BlockPos anchor;

    @Shadow
    protected Map<BlockPos, StructureBlockInfo> blocks;

    @WrapMethod(method = "removeBlocksFromWorld")
    private void vs$removeBlocksWithBatchedSplits(Level level, BlockPos offset, Operation<Void> original) {
        if (!(level instanceof ServerLevel serverLevel) || blocks.isEmpty()
            || !VSCoreConfig.SERVER.getSp().getEnableSplitting()) {
            original.call(level, offset);
            return;
        }

        BlockPos origin = anchor.offset(offset);
        Set<Long> visitedChunks = new HashSet<>();
        Set<Long> shipIds = new HashSet<>();
        for (StructureBlockInfo block : blocks.values()) {
            BlockPos pos = block.pos().offset(origin);
            int chunkX = pos.getX() >> 4;
            int chunkZ = pos.getZ() >> 4;
            if (visitedChunks.add(ChunkPos.asLong(chunkX, chunkZ))) {
                Ship ship = VSGameUtilsKt.getShipManagingPos(level, chunkX, chunkZ);
                if (ship != null) shipIds.add(ship.getId());
            }
        }

        var splitHandler = ValkyrienSkiesMod.getSplitHandler();
        splitHandler.withoutQueuingSplits(serverLevel, shipIds, () -> original.call(level, offset));
        if (shipIds.isEmpty()) return;
        if ((Object) this instanceof BearingContraption || (Object) this instanceof ClockworkContraption) {
            for (long shipId : shipIds) splitHandler.queueSplit(serverLevel, shipId);
        } else if (vs$defersSplit()) {
            vs$splitSources = shipIds.stream().mapToLong(Long::longValue).toArray();
        }
    }

    @Unique
    private boolean vs$defersSplit() {
        var type = ((Contraption) (Object) this).getType();
        return type == AllContraptionTypes.PISTON.value() || type == AllContraptionTypes.GANTRY.value()
            || type == AllContraptionTypes.PULLEY.value() || type == AllContraptionTypes.ELEVATOR.value()
            || type == AllContraptionTypes.MOUNTED.value();
    }

    @Inject(method = "writeNBT", at = @At("RETURN"), remap = false)
    private void vs$saveSplitSources(boolean spawnPacket, CallbackInfoReturnable<CompoundTag> cir) {
        if (!spawnPacket && vs$splitSources != null) cir.getReturnValue().putLongArray(vs$splitKey, vs$splitSources);
    }

    @Inject(method = "readNBT", at = @At("RETURN"), remap = false)
    private void vs$loadSplitSources(Level level, CompoundTag tag, boolean spawnData, CallbackInfo ci) {
        vs$splitSources = !spawnData && level instanceof ServerLevel && tag.contains(vs$splitKey) && vs$defersSplit()
            ? tag.getLongArray(vs$splitKey) : null;
    }

    @Inject(method = "addBlocksToWorld", at = @At("RETURN"), remap = false)
    private void vs$afterPlacement(Level level, StructureTransform transform, CallbackInfo ci) {
        if (level instanceof ServerLevel serverLevel) vs$finishSplitChecks(serverLevel);
    }

    @Override
    public void vs$finishSplitChecks(ServerLevel level) {
        if (vs$splitSources == null) return;
        long[] sources = vs$splitSources;
        vs$splitSources = null;
        if (!VSCoreConfig.SERVER.getSp().getEnableSplitting()) return;
        var handler = ValkyrienSkiesMod.getSplitHandler();
        for (long id : sources) handler.recheckAfterContraption(level, id);
    }

    @Redirect(method = "onEntityCreated", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean wrapOp(Level level, Entity entity) {
        // BlockPos anchor = blockFace.getConnectedPos();
        // movedContraption.setPos(anchor.getX() + .5f, anchor.getY(), anchor.getZ() + .5f);
        //
        // Derive anchor from the code above
        final BlockPos anchor = BlockPos.containing((int) Math.floor(entity.getX()), (int) Math.floor(entity.getY()), (int) Math.floor(entity.getZ()));
        boolean added = level.addFreshEntity(entity);
        if (added) {
            entity.moveTo(anchor.getX() + .5, anchor.getY(), anchor.getZ() + .5);
        }
        return added;
    }

    @Inject(method = "onEntityCreated", at = @At("HEAD"), remap = false)
    private void preOnEntityCreated(AbstractContraptionEntity entity, CallbackInfo ci) {
        if (entity.level() instanceof ServerLevel serverLevel) {
            ContraptionSegmentHelper.ensureContraptionSegment(serverLevel, entity);
        }
    }
}
