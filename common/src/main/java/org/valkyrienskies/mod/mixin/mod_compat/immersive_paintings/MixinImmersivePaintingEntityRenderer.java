package org.valkyrienskies.mod.mixin.mod_compat.immersive_paintings;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "immersive_paintings.client.render.entity.renderer.ImmersivePaintingEntityRenderer", remap = false)
public abstract class MixinImmersivePaintingEntityRenderer {
    @ModifyArg(
        method = "getTexture",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceTo(Lnet/minecraft/world/phys/Vec3;)D",
            remap = true),
        index = 0, require = 0
    )
    private Vec3 vs$worldPosition(Vec3 position) {
        return VSGameUtilsKt.toWorldCoordinates(Minecraft.getInstance().level, position);
    }
}
