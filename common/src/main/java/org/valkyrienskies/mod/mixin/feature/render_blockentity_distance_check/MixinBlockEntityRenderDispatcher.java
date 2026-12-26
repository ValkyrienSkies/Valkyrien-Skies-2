package org.valkyrienskies.mod.mixin.feature.render_blockentity_distance_check;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.Map;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.client.render.ShipRenderViews;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.render.batched.ShipBatchRenderer;
import org.valkyrienskies.mod.common.render.batched.ShipPieceBuffers;
import org.valkyrienskies.mod.mixinducks.client.render.BlockEntityRenderDispatcherDuck;

/**
 * This mixin fixes {@link BlockEntity}s belonging to ships not rendering.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public class MixinBlockEntityRenderDispatcher implements BlockEntityRenderDispatcherDuck {

    @Shadow
    public Level level;

    @Shadow
    private Map<BlockEntityType<?>, BlockEntityRenderer<?>> renderers;

    @Override
    public Object vs$renderers() {
        return renderers;
    }

    /**
     * This mixin fixes the culling of {@link BlockEntity}s that belong to a ship.
     */
    @WrapOperation(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;shouldRender(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/phys/Vec3;)Z"
        )
    )
    private <E extends BlockEntity> boolean isTileEntityInRenderRange(final BlockEntityRenderer<E> instance,
        final E blockEntity, final Vec3 cameraPos, final Operation<Boolean> operation,
        @Local(argsOnly = true) final MultiBufferSource source) {
        if (source instanceof ShipPieceBuffers piece) {
            return operation.call(instance, blockEntity, piece.cameraInShip(cameraPos));
        }

        if (ShipBatchRenderer.isRenderingInRange(blockEntity)) {
            return true;
        }

        final BlockPos pos = blockEntity.getBlockPos();
        if (!(VSGameUtilsKt.getLoadedShipManagingPos(level, pos) instanceof ClientShip ship)) {
            return operation.call(instance, blockEntity, cameraPos);
        }
        if (!ShipRenderViews.shouldRenderShip(ship)) return false;
        final ShipTransform transform = ship.getRenderTransform();
        final Vec3 local = ShipBatchRenderer.blockEntityCamera(transform, cameraPos);
        final Vec3 view = ShipBatchRenderer.blockEntityView(local, pos, transform.getScaling());
        return operation.call(instance, blockEntity, view);
    }

    /** Hands a batched ship's block entity the light the batched renderer already knows for it. */
    @WrapOperation(
        method = "setupAndRender",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;)I"
        )
    )
    private static int vs$batchedShipBlockEntityLight(final BlockAndTintGetter level, final BlockPos pos,
        final Operation<Integer> operation) {
        final int light = ShipBatchRenderer.takeRenderingLight(pos);
        return light != -1 ? light : operation.call(level, pos);
    }
}
