package org.valkyrienskies.mod.mixin.mod_compat.immersive_paintings;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.valkyrienskies.mod.compat.immersive_paintings.ImmersiveDecoration;

@Pseudo
@Mixin(targets = "immersive_paintings.entity.AbstractImmersiveDecorationEntity", remap = false)
public abstract class MixinAbstractImmersiveDecorationEntity implements ImmersiveDecoration {
}
