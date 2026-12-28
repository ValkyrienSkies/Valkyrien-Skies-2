package org.valkyrienskies.mod.mixin.feature.structure_template;

import com.google.common.collect.Lists;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.assembly.ICopyableBlock;
import org.valkyrienskies.mod.common.assembly.ICopyableEntity;
import org.valkyrienskies.mod.common.entity.handling.VSEntityManager;
import org.valkyrienskies.mod.common.entity.handling.WorldEntityHandler;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.create.CreateContraptionCapture;
import org.valkyrienskies.mod.compat.immersive_paintings.ImmersiveDecoration;
import org.valkyrienskies.mod.compat.powergrid.PowerGridCompat;
import org.valkyrienskies.mod.compat.powergrid.PowerGridWire;
import org.valkyrienskies.mod.util.StructureTemplateFillFromVoxelSet;

@Mixin(value = StructureTemplate.class)
public abstract class StructureTemplateMixin implements StructureTemplateFillFromVoxelSet {

    @Shadow
    private Vec3i size;

    @Final
    @Shadow
    private List<StructureTemplate.Palette> palettes;

    @Final
    @Shadow
    private List<StructureTemplate.StructureEntityInfo> entityInfoList;

    @Shadow
    private static List<StructureTemplate.StructureBlockInfo> buildInfoList(List<StructureTemplate.StructureBlockInfo> basicBlocks, List<StructureTemplate.StructureBlockInfo> blocksWithEntities, List<StructureTemplate.StructureBlockInfo> specialBlocks) {
        return null;
    }

    @Shadow
    private static void addToLists(StructureTemplate.StructureBlockInfo blockInfo, List<StructureTemplate.StructureBlockInfo> basicBlocks, List<StructureTemplate.StructureBlockInfo> blocksWithEntities, List<StructureTemplate.StructureBlockInfo> specialBlocks) {}

    @Unique
    private final List<Entity> vs$capturedEntities = new ArrayList<>();

    @Unique
    private final List<Entity> vs$placedVehicles = new ArrayList<>();

    @Unique
    private static final ThreadLocal<List<Entity>> vs$activeVehicles = new ThreadLocal<>();

    @Unique
    private static final String VS_RELOCATE_TILE = "valkyrienskies$relocateHangingTile";

    @Unique
    private static final String VS_MOVED_UUID = "valkyrienskies$movedUUID";

    @Unique
    private static final double VS_TOUCH_MARGIN = 1.0E-5;

    @WrapMethod(method = "placeInWorld")
    private boolean vs$placeWithVehicles(ServerLevelAccessor level, BlockPos pos, BlockPos pivot,
        StructurePlaceSettings settings, RandomSource random, int flags, Operation<Boolean> original) {
        List<Entity> previous = vs$activeVehicles.get();
        if (vs$capturedEntities.isEmpty() && previous == null) {
            return original.call(level, pos, pivot, settings, random, flags);
        }
        vs$activeVehicles.set(vs$capturedEntities.isEmpty() ? null : vs$placedVehicles);
        try {
            return original.call(level, pos, pivot, settings, random, flags);
        } finally {
            if (previous == null) vs$activeVehicles.remove();
            else vs$activeVehicles.set(previous);
        }
    }

    @WrapOperation(
        method = "createEntityIgnoreException",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityType;create(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/world/level/Level;)Ljava/util/Optional;")
    )
    private static Optional<Entity> vs$createMovedEntity(CompoundTag tag, Level level,
        Operation<Optional<Entity>> original) {
        if (tag.contains(VS_RELOCATE_TILE)) {
            tag.remove(VS_RELOCATE_TILE);
            ListTag pos = tag.getList("Pos", Tag.TAG_DOUBLE);
            if (pos.size() == 3) {
                tag.putInt("TileX", Mth.floor(pos.getDouble(0)));
                tag.putInt("TileY", Mth.floor(pos.getDouble(1)));
                tag.putInt("TileZ", Mth.floor(pos.getDouble(2)));
            }
        }
        List<Entity> vehicles = vs$activeVehicles.get();
        if (vehicles == null || !tag.hasUUID(VS_MOVED_UUID)) return original.call(tag, level);
        tag.putUUID(Entity.UUID_TAG, tag.getUUID(VS_MOVED_UUID));
        tag.remove(VS_MOVED_UUID);
        ListTag pos = tag.getList("Pos", Tag.TAG_DOUBLE);
        if (tag.contains(Entity.PASSENGERS_TAG, Tag.TAG_LIST)) vs$preparePassengers(tag, pos);
        Optional<Entity> vehicle = Optional.ofNullable(EntityType.loadEntityRecursive(tag, level, e -> e));
        vehicle.ifPresent(vehicles::add);
        return vehicle;
    }

    @Unique
    private static void vs$preparePassengers(CompoundTag vehicle, ListTag pos) {
        ListTag passengers = vehicle.getList(Entity.PASSENGERS_TAG, Tag.TAG_COMPOUND);
        for (int i = 0; i < passengers.size(); i++) {
            CompoundTag passenger = passengers.getCompound(i);
            // Keep the UUID: Create contraptions map seated passengers by it. Safe because the originals are discarded
            // Start at the vehicle's new position; positionRider fixes the offset on the next tick
            if (pos.size() == 3) passenger.put("Pos", pos.copy());
            vs$preparePassengers(passenger, pos);
        }
    }

    @Override
    public @NotNull List<Entity> vs$getCapturedEntities() {
        return vs$capturedEntities;
    }

    @Override
    public @NotNull List<Entity> vs$takePlacedVehicles() {
        List<Entity> vehicles = List.copyOf(vs$placedVehicles);
        vs$placedVehicles.clear();
        return vehicles;
    }

    @Override
    public void vs$fillFromVoxelSet(@NotNull Level level, @NotNull Iterable<BlockPos> voxels,
        @Nullable ServerShip ship, @NotNull List<ServerShip> shipsBeingCopied, @NotNull Map<Long, Vector3d> centerPositions,
        @NotNull BlockPos min, @NotNull BlockPos max, @Nullable Set<BlockPos> ownedVoxels) {

        List<StructureTemplate.StructureBlockInfo> basicBlocks = Lists.newArrayList();
        List<StructureTemplate.StructureBlockInfo> blocksWithEntities = Lists.newArrayList();
        List<StructureTemplate.StructureBlockInfo> specialBlocks = Lists.newArrayList();

        for (BlockPos currentWorldPos : voxels) {
            BlockPos relativePos = currentWorldPos.subtract(min);
            BlockState blockState = level.getBlockState(currentWorldPos);

            BlockEntity blockEntity = level.getBlockEntity(currentWorldPos);
            StructureTemplate.StructureBlockInfo blockInfo;

            Block block = blockState.getBlock();
            CompoundTag customTag = null;
            if (block instanceof ICopyableBlock) {
                customTag = ((ICopyableBlock) block).onCopy((ServerLevel) level, currentWorldPos, blockState, blockEntity, shipsBeingCopied, centerPositions);
            }

            if (customTag != null) {
                blockInfo = new StructureTemplate.StructureBlockInfo(relativePos, blockState, customTag);
            } else if (blockEntity != null) {
                blockInfo = new StructureTemplate.StructureBlockInfo(relativePos, blockState, blockEntity.saveWithId());
            } else {
                blockInfo = new StructureTemplate.StructureBlockInfo(relativePos, blockState, null);
            }

            addToLists(blockInfo, basicBlocks, blocksWithEntities, specialBlocks);
        }

        this.size = new Vec3i(
            max.getX() - min.getX() + 1,
            max.getY() - min.getY() + 1,
            max.getZ() - min.getZ() + 1
        );

        List<StructureTemplate.StructureBlockInfo> finalBlockList = buildInfoList(basicBlocks, blocksWithEntities, specialBlocks);
        this.palettes.clear();
        this.palettes.add(PaletteInvoker.invokeInit(finalBlockList));

        this.vs$fillEntities(level, ship, min, max, shipsBeingCopied, centerPositions, ownedVoxels);
    }

    @Unique
    private void vs$fillEntities(
        Level level,
        ServerShip ship,
        BlockPos min,
        BlockPos max,
        @NotNull List<ServerShip> shipsBeingCopied,
        @NotNull Map<Long, Vector3d> centerPositions,
        @Nullable Set<BlockPos> ownedVoxels
    ) {
        this.entityInfoList.clear();
        this.vs$capturedEntities.clear();
        this.vs$placedVehicles.clear();

        AABB bounds = new AABB(
            min.getX(), min.getY(), min.getZ(),
            max.getX() + 1.0, max.getY() + 1.0, max.getZ() + 1.0
        );
        if (ownedVoxels != null) bounds = bounds.inflate(1.0);

        List<Entity> entities = new ArrayList<>(level.getEntitiesOfClass(
            Entity.class,
            bounds,
            (e) -> {
                ServerShip entityShip = (ServerShip)ValkyrienSkies.getShipManagingEntity(e);
                return
                    !e.isPassenger()
                    && !(e instanceof Player)
                    // Entities that live in the world stay there
                    && VSEntityManager.INSTANCE.getHandler(e) != WorldEntityHandler.INSTANCE
                    && (
                        (ship == null && entityShip == null)
                        || (ship != null && entityShip != null && ship.getId() == entityShip.getId())
                    )
                    && (ownedVoxels == null || vs$isOwnedBy(e, ownedVoxels));
            }
        ));

        if (ownedVoxels != null && LoadedMods.getCreate()) {
            // Contraption entities can be outside the bounds, far from their controller
            Set<Entity> seen = new HashSet<>(entities);
            for (Entity contraption : CreateContraptionCapture.findControlledContraptions(level, ownedVoxels)) {
                if (!contraption.isPassenger() && seen.add(contraption)) entities.add(contraption);
            }
        }

        for (Entity entity : entities) {
            // Even-sized paintings are centred on a block edge, which would floor to the wrong block
            BlockPos attachment = vs$attachment(entity);
            Vec3 worldPos = attachment != null ? Vec3.atCenterOf(attachment) : entity.position();
            Vec3 relativePos = worldPos.subtract(
                min.getX(),
                min.getY(),
                min.getZ()
            );

            BlockPos relativeBlockPos = new BlockPos(
                Mth.floor(relativePos.x),
                Mth.floor(relativePos.y),
                Mth.floor(relativePos.z)
            );

            CompoundTag entityNbt = new CompoundTag();
            entity.saveWithoutId(entityNbt);
            if (ownedVoxels != null && entity instanceof PowerGridWire && !PowerGridCompat.movesWith(entityNbt, ownedVoxels)) {
                continue;
            }
            if (attachment != null) entityNbt.putBoolean(VS_RELOCATE_TILE, true);
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            if (ownedVoxels != null && (entity.isVehicle() || type.equals("fairylights:fastener"))) {
                entityNbt.putUUID(VS_MOVED_UUID, entity.getUUID());
            }
            entityNbt.putString("id", type);

            CompoundTag customTag = null;
            if (entity instanceof ICopyableEntity copyable) {
                customTag = copyable.onCopy((ServerLevel) level, entityNbt.copy(), shipsBeingCopied, centerPositions);
            }

            StructureTemplate.StructureEntityInfo entityInfo;
            if (customTag != null) {
                entityInfo = new StructureTemplate.StructureEntityInfo(relativePos, relativeBlockPos, customTag);
            } else {
                entityInfo = new StructureTemplate.StructureEntityInfo(relativePos, relativeBlockPos, entityNbt);
            }

            this.entityInfoList.add(entityInfo);
            // Glue across a split stays on both ships
            if (ownedVoxels != null && (!LoadedMods.getCreate() || !CreateContraptionCapture.gluesUnmovedBlocks(entity, ownedVoxels))) {
                this.vs$capturedEntities.add(entity);
            }
        }
    }

    @Unique
    private static @Nullable BlockPos vs$attachment(Entity entity) {
        if (entity instanceof HangingEntity hanging) return hanging.getPos();
        if (entity instanceof ImmersiveDecoration decoration) return decoration.getAttachmentPos();
        return null;
    }

    @Unique
    private static boolean vs$isOwnedBy(Entity entity, Set<BlockPos> voxels) {
        if (LoadedMods.getCreate()) {
            Boolean owned = CreateContraptionCapture.isOwnedBy(entity, voxels);
            if (owned != null) return owned;
        }
        BlockPos pos = vs$attachment(entity);
        if (pos != null) {
            return voxels.contains(pos) || voxels.contains(pos.relative(entity.getDirection().getOpposite()));
        }
        Stream<BlockPos> touchedBlocks = BlockPos.betweenClosedStream(entity.getBoundingBox().inflate(VS_TOUCH_MARGIN));
        return touchedBlocks.anyMatch(voxels::contains);
    }
}
