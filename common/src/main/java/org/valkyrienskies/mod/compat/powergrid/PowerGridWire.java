package org.valkyrienskies.mod.compat.powergrid;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public interface PowerGridWire {
    @Nullable
    Vec3 raycast(Vec3 from, Vec3 to);
}
