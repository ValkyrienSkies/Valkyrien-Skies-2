package org.valkyrienskies.mod.fabric.mixin.client.render;

import net.fabricmc.fabric.api.rendering.data.v1.RenderAttachedBlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.valkyrienskies.mod.common.render.batched.ShipShadeRemovingGetter;

@Mixin(
    value = ShipShadeRemovingGetter.class,
    targets = "org.valkyrienskies.mod.common.render.batched.DistantShipBlockView",
    remap = false
)
public abstract class MixinShipBlockView implements RenderAttachedBlockView {
}
