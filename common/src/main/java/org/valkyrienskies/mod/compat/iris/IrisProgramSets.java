package org.valkyrienskies.mod.compat.iris;

import java.util.ServiceLoader;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;

/**
 * {@link ProgramSet} calls whose signature differs between Iris (Fabric) and Oculus (Forge). Iris 1.7 returns the
 * composite programs from {@code getComposite(ProgramArrayId)}, Oculus 1.8 from {@code getComposite()}; calling the
 * wrong one is a NoSuchMethodError while a shader pack loads. Each platform module implements this against the API it
 * ships with, registered under META-INF/services.
 */
public interface IrisProgramSets {
    ProgramSource[] getComposite(ProgramSet set);

    static ProgramSource[] composite(final ProgramSet set) {
        return Platform.INSTANCE.getComposite(set);
    }

    final class Platform {
        private static final IrisProgramSets INSTANCE =
            ServiceLoader.load(IrisProgramSets.class).findFirst().orElseThrow();

        private Platform() {
        }
    }
}
