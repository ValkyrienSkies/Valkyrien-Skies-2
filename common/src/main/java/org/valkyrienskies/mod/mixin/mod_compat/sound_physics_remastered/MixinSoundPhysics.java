package org.valkyrienskies.mod.mixin.mod_compat.sound_physics_remastered;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Pseudo
@Mixin(targets = "com.sonicether.soundphysics.SoundPhysics", remap = false)
public abstract class MixinSoundPhysics {

    @WrapOperation(
        method = "processSound*",
        at = @At(value = "INVOKE", target = "Lcom/sonicether/soundphysics/SoundPhysics;evaluateEnvironment"),
        require = 0
    )
    private static Vec3 vs$evaluateShipSound(final int source, final double x, final double y, final double z,
        final SoundSource category, @Coerce final Object sound, final boolean reverb, final Operation<Vec3> original) {
        final ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !VSGameUtilsKt.isBlockInShipyard(level, x, y, z)) {
            return original.call(source, x, y, z, category, sound, reverb);
        }
        if (!(VSGameUtilsKt.getShipManagingPos(level, x, y, z) instanceof ClientShip ship)) {
            return null;
        }
        final Vector3d world = ship.getShipToWorld().transformPosition(new Vector3d(x, y, z));
        return original.call(source, world.x, world.y, world.z, category, sound, reverb);
    }
}
