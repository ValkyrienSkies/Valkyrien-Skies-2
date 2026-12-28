package org.valkyrienskies.mod.compat.flooding.shaders;

import java.util.Locale;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

enum FluidShaderPack {
    NONE, COMPLEMENTARY, PHOTON, BLISS, DERIVATIVE, ITERATION_RP, BSL;

    static FluidShaderPack identify(final @Nullable String name, final @Nullable Map<String, String> translations) {
        if (translations != null) {
            if (translations.containsKey("profile.COMPLEMENTARY") && translations.containsKey("option.SHADER_STYLE")) {
                return COMPLEMENTARY;
            }
            if (translations.getOrDefault("option.ABOUT", "").startsWith("BSL v10.")) return BSL;
            if (translations.getOrDefault("profile.SHADER_VERSION_LABEL", "").startsWith("Bliss V2.")) return BLISS;
            if (translations.getOrDefault("screen.INFO", "").endsWith("Derivative Shaders")
                && translations.getOrDefault("screen.INFO.comment", "").contains("Derivative by")) return DERIVATIVE;
            if (translations.containsKey("screen.photonics_sharp")
                && translations.containsKey("option.PHOTONICS_LIGHTING_MODE")) return PHOTON;
        }
        if (name == null) return NONE;
        final String file = name.toLowerCase(Locale.ROOT);
        if (file.startsWith("complementaryreimagined_r5.") || file.startsWith("complementaryunbound_r5.")) {
            return COMPLEMENTARY;
        }
        if (file.startsWith("bsl_v10.")) return BSL;
        if (file.startsWith("photon_v1.")) return PHOTON;
        if (file.startsWith("bliss_v2.")) return BLISS;
        if (file.startsWith("derivative-shaders-")) return DERIVATIVE;
        if (file.startsWith("iterationrp-shaders-v0.")) return ITERATION_RP;
        return NONE;
    }
}
