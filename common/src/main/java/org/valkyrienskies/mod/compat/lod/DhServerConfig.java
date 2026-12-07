package org.valkyrienskies.mod.compat.lod;

import com.seibel.distanthorizons.core.config.Config;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class DhServerConfig {

    private static final Logger LOGGER = LogManager.getLogger("Valkyrien Skies DH compat");
    private static volatile boolean unavailable;

    private DhServerConfig() {
    }

    public static int maxLodDistanceBlocks() {
        if (unavailable) {
            return 0;
        }
        try {
            final Integer sync = Config.Server.maxSyncOnLoadRequestDistance.get();
            final Integer generation = Config.Server.maxGenerationRequestDistance.get();
            final int chunks = Math.max(sync == null ? 0 : sync, generation == null ? 0 : generation);
            return Math.max(0, chunks) * 16;
        } catch (final Throwable t) {
            unavailable = true;
            LOGGER.warn("Could not read Distant Horizons' server LOD distance; using the default ship render "
                + "distance limit instead", t);
            return 0;
        }
    }
}
