package org.valkyrienskies.mod.common.render.light;

import org.lwjgl.opengl.GL20;

public final class ShipShadowUniforms {
    final int shadowStrength;
    final int shadeStrength;
    final int softness;
    final int blurGrowth;
    final int map;
    final int compare;
    final int enabled;
    final int origin;
    final int height;
    final int cascades;

    private ShipShadowUniforms(final int programId) {
        shadowStrength = GL20.glGetUniformLocation(programId, "u_VsShipShadowStrength");
        shadeStrength = GL20.glGetUniformLocation(programId, "u_VsShipShadeStrength");
        softness = GL20.glGetUniformLocation(programId, "u_VsShipShadowSoftness");
        blurGrowth = GL20.glGetUniformLocation(programId, "u_VsShipShadowBlurGrowth");
        map = GL20.glGetUniformLocation(programId, "u_VsShipShadowMap");
        compare = GL20.glGetUniformLocation(programId, "u_VsShipShadowCompare");
        enabled = GL20.glGetUniformLocation(programId, "u_VsShipShadowMapEnabled");
        origin = GL20.glGetUniformLocation(programId, "u_VsShipShadowOrigin");
        height = GL20.glGetUniformLocation(programId, "u_VsShipShadowHeight");
        cascades = GL20.glGetUniformLocation(programId, "u_VsShipShadowCascades");
    }

    public static ShipShadowUniforms lookup(final int programId) {
        return new ShipShadowUniforms(programId);
    }
}
