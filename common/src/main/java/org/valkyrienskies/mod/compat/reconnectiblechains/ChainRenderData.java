package org.valkyrienskies.mod.compat.reconnectiblechains;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.entity.Entity;

public interface ChainRenderData {
    void vs$prepareChain(Entity knot, float tick);
    void vs$alignChain(PoseStack pose);
}
