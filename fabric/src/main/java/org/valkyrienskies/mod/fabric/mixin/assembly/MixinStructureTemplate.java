package org.valkyrienskies.mod.fabric.mixin.assembly;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureEntityInfo;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.util.EntityStructureProcessor;

@Mixin(StructureTemplate.class)
public class MixinStructureTemplate {
    @Shadow
    @Final
    private List<StructureEntityInfo> entityInfoList;

    @Unique
    private StructurePlaceSettings vs$currentSettings;

    @Shadow
    private static Optional<Entity> createEntityIgnoreException(final ServerLevelAccessor level, final CompoundTag tag) {
        throw new AssertionError();
    }

    @Inject(method = "placeInWorld", at = @At("HEAD"))
    private void vs$captureSettings(
        final ServerLevelAccessor level, final BlockPos pos, final BlockPos pos2,
        final StructurePlaceSettings settings, final net.minecraft.util.RandomSource random, final int flags,
        final CallbackInfoReturnable<Boolean> cir
    ) {
        this.vs$currentSettings = settings;
    }

    @Inject(method = "placeInWorld", at = @At("RETURN"))
    private void vs$releaseSettings(
        final ServerLevelAccessor level, final BlockPos pos, final BlockPos pos2,
        final StructurePlaceSettings settings, final net.minecraft.util.RandomSource random, final int flags,
        final CallbackInfoReturnable<Boolean> cir
    ) {
        this.vs$currentSettings = null;
    }

    @Inject(method = "placeEntities", at = @At("HEAD"), cancellable = true)
    private void vs$placeEntitiesProcessed(
        final ServerLevelAccessor level, final BlockPos offset, final Mirror mirror, final Rotation rotation,
        final BlockPos pivot, final BoundingBox boundingBox, final boolean finalizeEntities,
        final CallbackInfo ci
    ) {
        final StructurePlaceSettings settings = this.vs$currentSettings;
        if (settings == null) {
            return;
        }

        final StructureTemplate self = (StructureTemplate) (Object) this;

        for (final StructureTemplate.StructureEntityInfo raw : this.entityInfoList) {
            final Vec3 transformedPos = StructureTemplate.transform(raw.pos, mirror, rotation, pivot)
                .add(offset.getX(), offset.getY(), offset.getZ());
            final BlockPos transformedBlockPos = StructureTemplate.transform(raw.blockPos, mirror, rotation, pivot)
                .offset(offset);

            StructureTemplate.StructureEntityInfo info =
                new StructureTemplate.StructureEntityInfo(transformedPos, transformedBlockPos, raw.nbt);

            for (final StructureProcessor processor : settings.getProcessors()) {
                if (processor instanceof EntityStructureProcessor entityProcessor) {
                    info = entityProcessor.processEntity(level, offset, raw, info, settings, self);
                    if (info == null) {
                        break;
                    }
                }
            }

            if (info == null) {
                continue;
            }

            if (boundingBox != null && !boundingBox.isInside(info.blockPos)) {
                continue;
            }

            final CompoundTag tag = info.nbt.copy();
            final Vec3 finalPos = info.pos;
            final ListTag posTag = new ListTag();
            posTag.add(DoubleTag.valueOf(finalPos.x));
            posTag.add(DoubleTag.valueOf(finalPos.y));
            posTag.add(DoubleTag.valueOf(finalPos.z));
            tag.put("Pos", posTag);
            tag.remove("UUID");

            createEntityIgnoreException(level, tag).ifPresent(entity -> {
                float yaw = entity.rotate(rotation);
                yaw += entity.mirror(mirror) - entity.getYRot();
                entity.moveTo(finalPos.x, finalPos.y, finalPos.z, yaw, entity.getXRot());
                if (finalizeEntities && entity instanceof Mob mob) {
                    mob.finalizeSpawn(
                        level,
                        level.getCurrentDifficultyAt(BlockPos.containing(finalPos)),
                        MobSpawnType.STRUCTURE,
                        null,
                        tag
                    );
                }
                level.addFreshEntityWithPassengers(entity);
            });
        }

        ci.cancel();
    }
}
