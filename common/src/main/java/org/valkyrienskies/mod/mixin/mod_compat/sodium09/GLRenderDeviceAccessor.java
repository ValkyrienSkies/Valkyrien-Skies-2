package org.valkyrienskies.mod.mixin.mod_compat.sodium09;

import net.caffeinemc.mods.sodium.client.gl.device.GLRenderDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Whether Sodium's render device is in managed code. {@code RenderDevice.exitManagedCode()} deactivates
 * the device whoever activated it, so code that may run inside Sodium's own chunk pass has to know whether
 * it is the one that entered, or it would switch the device off under the pass still using it.
 */
@Mixin(value = GLRenderDevice.class, remap = false)
public interface GLRenderDeviceAccessor {
    @Accessor("isActive")
    boolean vs$isActive();
}
