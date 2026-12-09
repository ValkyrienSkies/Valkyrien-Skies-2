package org.valkyrienskies.mod.forge.compat.iris;

import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import org.valkyrienskies.mod.compat.iris.IrisProgramSets;

/** Oculus 1.8: the composite programs have their own getter. */
public final class OculusProgramSets implements IrisProgramSets {
    @Override
    public ProgramSource[] getComposite(final ProgramSet set) {
        return set.getComposite();
    }
}
