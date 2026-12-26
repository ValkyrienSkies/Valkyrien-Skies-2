package org.valkyrienskies.mod.mixin.mod_compat.reconnectiblechains.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.compat.reconnectiblechains.ChainRenderData;

@Pseudo
@Mixin(targets = "com.evandev.connectiblechains.client.render.entity.state.ChainKnotEntityRenderState$ChainData",
    remap = false)
public abstract class MixinChainRenderData implements ChainRenderData {
    @Shadow public Vec3 startPos;
    @Shadow public Vec3 endPos;
    @Shadow public Vec3 offset;
    @Shadow public boolean useBaked;

    @Unique private ShipTransform vs$frame;

    @Override
    public void vs$prepareChain(Entity knot, float tick) {
        vs$frame = null;
        if (!(knot.level() instanceof ClientLevel level)) return;
        ClientShip start = VSGameUtilsKt.getLoadedShipManagingPos(level, startPos);
        ClientShip end = VSGameUtilsKt.getLoadedShipManagingPos(level, endPos);
        if (start == end) return;

        useBaked = false;
        Vec3 anchor = knot.getPosition(tick);
        ClientShip owner = VSGameUtilsKt.getLoadedShipManagingPos(level, anchor);
        if (owner != null) vs$frame = owner.getRenderTransform();
        startPos = VSGameUtilsKt.toWorldRenderCoordinates(level, startPos);
        endPos = VSGameUtilsKt.toWorldRenderCoordinates(level, endPos);
        offset = VSGameUtilsKt.toShipRenderCoordinates(level, anchor, startPos).subtract(anchor);
    }

    @Override
    public void vs$alignChain(PoseStack pose) {
        if (vs$frame == null) return;
        final Vector3dc scale = vs$frame.getShipToWorldScaling();
        pose.scale((float) (1 / scale.x()), (float) (1 / scale.y()), (float) (1 / scale.z()));
        pose.mulPose(new Quaternionf(vs$frame.getShipToWorldRotation()).conjugate());
    }
}
