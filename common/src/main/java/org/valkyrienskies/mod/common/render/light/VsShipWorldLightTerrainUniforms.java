package org.valkyrienskies.mod.common.render.light;

import org.lwjgl.opengl.GL20;
import org.valkyrienskies.mod.common.config.VSGameConfig;

public final class VsShipWorldLightTerrainUniforms {

    private VsShipWorldLightTerrainUniforms() {
    }

    public static final class Locations {
        final ShipShadowUniforms shadow;
        final int emitters;
        final int emitterCount;
        final int glowEnabled;
        final int cameraPos;

        private Locations(final int programId) {
            shadow = ShipShadowUniforms.lookup(programId);
            emitters = GL20.glGetUniformLocation(programId, "u_VsShipEmitters");
            emitterCount = GL20.glGetUniformLocation(programId, "u_VsShipEmitterCount");
            glowEnabled = GL20.glGetUniformLocation(programId, "u_VsShipGlowEnabled");
            cameraPos = GL20.glGetUniformLocation(programId, "u_VsShipLightCameraPos");
        }
    }

    public static Locations lookup(final int programId) {
        return new Locations(programId);
    }

    public static void setupForProgram(final int programId, final double camX, final double camY,
        final double camZ) {
        setupForProgram(lookup(programId), camX, camY, camZ);
    }

    public static void setupForProgram(final Locations locations, final double camX, final double camY,
        final double camZ) {
        ShipShadowRenderer.bind(locations.shadow);
        final boolean lighting = VSGameConfig.CLIENT.isShipToWorldLightingEnabled();
        if (lighting) VsDynamicLight.getShipEmitterList().bind(VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setInt(locations.emitters, VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setInt(locations.emitterCount, lighting ? VsDynamicLight.getShipEmitterList().size() : 0);
        setInt(locations.glowEnabled, lighting ? 1 : 0);
        if (locations.cameraPos >= 0) {
            GL20.glUniform3f(locations.cameraPos, (float) camX, (float) camY, (float) camZ);
        }
    }

    public static void disableForProgram(final Locations locations) {
        setInt(locations.shadow.map, ShipShadowMap.TEXTURE_UNIT);
        setInt(locations.shadow.compare, ShipShadowMap.COMPARISON_TEXTURE_UNIT);
        setInt(locations.emitters, VsDynamicLight.SHIP_EMITTER_LIST_TEXTURE_UNIT);
        setInt(locations.glowEnabled, 0);
        setInt(locations.shadow.enabled, 0);
        if (locations.shadow.shadowStrength >= 0) GL20.glUniform1f(locations.shadow.shadowStrength, 0.0f);
    }

    public static void disableForProgram(final int programId) {
        disableForProgram(lookup(programId));
    }

    private static void setInt(final int location, final int value) {
        if (location >= 0) {
            GL20.glUniform1i(location, value);
        }
    }
}
