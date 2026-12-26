package org.valkyrienskies.mod.mixin.mod_compat.vivecraft;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "org.vivecraft.client_vr.gameplay.VRPlayer", remap = false)
public interface VRPlayerAccessor {
    @Accessor("roomOrigin")
    Vec3 vs$getRoomOrigin();

    @Invoker("setRoomOrigin")
    void vs$setRoomOrigin(double x, double y, double z, boolean reset);
}
