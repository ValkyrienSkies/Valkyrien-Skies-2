package org.valkyrienskies.mod.fabric.compat.iris;

import net.irisshaders.iris.shaderpack.loading.ProgramArrayId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import org.valkyrienskies.mod.compat.iris.IrisProgramSets;

/** Iris 1.7: composite programs are one of the program arrays. */
public final class FabricIrisProgramSets implements IrisProgramSets {
    @Override
    public ProgramSource[] getComposite(final ProgramSet set) {
        return set.getComposite(ProgramArrayId.Composite);
    }
}
