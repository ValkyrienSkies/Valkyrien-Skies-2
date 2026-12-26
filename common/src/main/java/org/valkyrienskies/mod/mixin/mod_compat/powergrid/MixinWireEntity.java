package org.valkyrienskies.mod.mixin.mod_compat.powergrid;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.valkyrienskies.mod.compat.powergrid.PowerGridWire;

@Pseudo
@Mixin(targets = {
    "org.patryk3211.powergrid.electricity.wire.BlockWireEntity",
    "org.patryk3211.powergrid.electricity.wire.HangingWireEntity",
    "org.patryk3211.powergrid.electricity.wire.powercord.CordEntity"
}, remap = false)
public abstract class MixinWireEntity implements PowerGridWire {
}
