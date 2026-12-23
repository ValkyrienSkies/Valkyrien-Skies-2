package org.valkyrienskies.mod.mixin.mod_compat.iris;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.render.light.VsDynamicLight;
import org.valkyrienskies.mod.compat.iris.IrisProgramLink;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Patched;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Plan;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Program;

/**
 * Hands Sodium the shader pack's terrain programs with the VS lighting patches in; see
 * {@link IrisTerrainLightingShader}. Each program's stages are patched together, since the AO varyings run from the
 * vertex shader through any tessellation and geometry stages to the fragment shader.
 *
 * <p>The getters are hot: VS asks them every chunk draw, shadow pass included, whether the pack has terrain
 * programs (IrisCompat.hasTerrainShaderOverride). Iris returns the same stored sources each time, so each program is
 * patched once and the result kept against the identity of the sources it came from.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.SodiumTerrainPipeline", remap = false)
public abstract class MixinIrisTerrainLightingPipeline {
    @Unique private static final Logger vs$LOGGER = LogManager.getLogger("Valkyrien Skies Iris Terrain");
    @Unique private static final Set<String> vs$noted = ConcurrentHashMap.newKeySet();
    @Unique private static final String[] vs$NAMES = {"terrain solid", "terrain cutout", "translucent"};

    @Shadow public abstract Optional<String> getTerrainSolidVertexShaderSource();
    @Shadow public abstract Optional<String> getTerrainSolidTessControlShaderSource();
    @Shadow public abstract Optional<String> getTerrainSolidTessEvalShaderSource();
    @Shadow public abstract Optional<String> getTerrainSolidGeometryShaderSource();
    @Shadow public abstract Optional<String> getTerrainSolidFragmentShaderSource();
    @Shadow public abstract Optional<String> getTerrainCutoutVertexShaderSource();
    @Shadow public abstract Optional<String> getTerrainCutoutTessControlShaderSource();
    @Shadow public abstract Optional<String> getTerrainCutoutTessEvalShaderSource();
    @Shadow public abstract Optional<String> getTerrainCutoutGeometryShaderSource();
    @Shadow public abstract Optional<String> getTerrainCutoutFragmentShaderSource();
    @Shadow public abstract Optional<String> getTranslucentVertexShaderSource();
    @Shadow public abstract Optional<String> getTranslucentTessControlShaderSource();
    @Shadow public abstract Optional<String> getTranslucentTessEvalShaderSource();
    @Shadow public abstract Optional<String> getTranslucentGeometryShaderSource();
    @Shadow public abstract Optional<String> getTranslucentFragmentShaderSource();

    /** Set while the raw sources are read through the getters, which then hand them over unpatched. */
    @Unique private boolean vs$readingRaw;
    @Unique private final Program[] vs$raw = new Program[3];
    @Unique private final Program[] vs$patched = new Program[3];
    /**
     * The variant each program was patched for (VSGameConfig.shipAoMerging, whether ship AO's distance tiers dither, and
     * whether there are compute shaders for ships' light): the patch bakes it in, so a change re-patches.
     */
    @Unique private final String[] vs$aoVariant = new String[3];

    // ----- solid
    @ModifyReturnValue(method = "getTerrainSolidVertexShaderSource", at = @At("RETURN"))
    private Optional<String> vs$solidVertex(final Optional<String> source) { return vs$part(source, 0, 0); }

    @ModifyReturnValue(method = "getTerrainSolidTessControlShaderSource", at = @At("RETURN"))
    private Optional<String> vs$solidTessControl(final Optional<String> source) { return vs$part(source, 0, 1); }

    @ModifyReturnValue(method = "getTerrainSolidTessEvalShaderSource", at = @At("RETURN"))
    private Optional<String> vs$solidTessEval(final Optional<String> source) { return vs$part(source, 0, 2); }

    @ModifyReturnValue(method = "getTerrainSolidGeometryShaderSource", at = @At("RETURN"))
    private Optional<String> vs$solidGeometry(final Optional<String> source) { return vs$part(source, 0, 3); }

    @ModifyReturnValue(method = "getTerrainSolidFragmentShaderSource", at = @At("RETURN"))
    private Optional<String> vs$solidFragment(final Optional<String> source) { return vs$part(source, 0, 4); }

    // ----- cutout
    @ModifyReturnValue(method = "getTerrainCutoutVertexShaderSource", at = @At("RETURN"))
    private Optional<String> vs$cutoutVertex(final Optional<String> source) { return vs$part(source, 1, 0); }

    @ModifyReturnValue(method = "getTerrainCutoutTessControlShaderSource", at = @At("RETURN"))
    private Optional<String> vs$cutoutTessControl(final Optional<String> source) { return vs$part(source, 1, 1); }

    @ModifyReturnValue(method = "getTerrainCutoutTessEvalShaderSource", at = @At("RETURN"))
    private Optional<String> vs$cutoutTessEval(final Optional<String> source) { return vs$part(source, 1, 2); }

    @ModifyReturnValue(method = "getTerrainCutoutGeometryShaderSource", at = @At("RETURN"))
    private Optional<String> vs$cutoutGeometry(final Optional<String> source) { return vs$part(source, 1, 3); }

    @ModifyReturnValue(method = "getTerrainCutoutFragmentShaderSource", at = @At("RETURN"))
    private Optional<String> vs$cutoutFragment(final Optional<String> source) { return vs$part(source, 1, 4); }

    // ----- translucent
    @ModifyReturnValue(method = "getTranslucentVertexShaderSource", at = @At("RETURN"))
    private Optional<String> vs$translucentVertex(final Optional<String> source) { return vs$part(source, 2, 0); }

    @ModifyReturnValue(method = "getTranslucentTessControlShaderSource", at = @At("RETURN"))
    private Optional<String> vs$translucentTessControl(final Optional<String> source) { return vs$part(source, 2, 1); }

    @ModifyReturnValue(method = "getTranslucentTessEvalShaderSource", at = @At("RETURN"))
    private Optional<String> vs$translucentTessEval(final Optional<String> source) { return vs$part(source, 2, 2); }

    @ModifyReturnValue(method = "getTranslucentGeometryShaderSource", at = @At("RETURN"))
    private Optional<String> vs$translucentGeometry(final Optional<String> source) { return vs$part(source, 2, 3); }

    @ModifyReturnValue(method = "getTranslucentFragmentShaderSource", at = @At("RETURN"))
    private Optional<String> vs$translucentFragment(final Optional<String> source) { return vs$part(source, 2, 4); }

    // ----- shadow: VS lights nothing in it, but a ship going through a portal is cut here as well
    @Shadow public abstract Optional<String> getShadowVertexShaderSource();
    @Shadow public abstract Optional<String> getShadowTessControlShaderSource();
    @Shadow public abstract Optional<String> getShadowTessEvalShaderSource();
    @Shadow public abstract Optional<String> getShadowGeometryShaderSource();
    @Shadow public abstract Optional<String> getShadowFragmentShaderSource();

    @Unique private String vs$rawShadow, vs$cutShadow;

    @ModifyReturnValue(method = "getShadowVertexShaderSource", at = @At("RETURN"))
    private Optional<String> vs$shadowVertex(final Optional<String> source) {
        if (source == null || source.isEmpty()) return source;
        if (vs$rawShadow != source.get()) {
            final Program raw = vs$read(source, getShadowTessControlShaderSource(), getShadowTessEvalShaderSource(),
                getShadowGeometryShaderSource(), getShadowFragmentShaderSource());
            if (raw == null) return source;
            final Patched cut = IrisTerrainLightingShader.patchCuts(raw, IrisProgramLink::failure);
            vs$note("shadow", cut.note());
            vs$rawShadow = source.get();
            vs$cutShadow = cut.program().vertex();
        }
        return Optional.of(vs$cutShadow);
    }

    @Unique
    private static void vs$note(final String name, final String note) {
        if (note != null && vs$noted.add(name + note)) vs$LOGGER.warn("Shader pack's {} program: {}", name, note);
    }

    /** Stage {@code part} (vertex, tess control, tess eval, geometry, fragment) of program {@code index}, patched. */
    @Unique
    private Optional<String> vs$part(final Optional<String> source, final int index, final int part) {
        if (vs$readingRaw || source == null || source.isEmpty()) return source;
        final Program patched = vs$program(index);
        if (patched == null) return source;
        final String result = switch (part) {
            case 0 -> patched.vertex();
            case 1 -> patched.tessControl();
            case 2 -> patched.tessEval();
            case 3 -> patched.geometry();
            default -> patched.fragment();
        };
        return result == null ? source : Optional.of(result);
    }

    @Unique
    private Program vs$program(final int index) {
        final Program raw = vs$raw(index);
        // Oculus 1.8 hands out null getters while it builds the pipeline: nothing to patch yet.
        if (raw == null) return null;
        final boolean dither = IrisTerrainLightingShader.dithersLod();
        final boolean compute = VsDynamicLight.canUseCompute();
        final String variant = org.valkyrienskies.mod.common.config.VSGameConfig.CLIENT.getShipAoMerging()
            + (dither ? "/dither" : "/crossfade") + (compute ? "/compute" : "");
        if (vs$isPatched(index, raw, variant)) return vs$patched[index];
        // All three together, so that the driver works on them at the same time: each takes it seconds.
        final Program[] raws = new Program[3];
        final Plan[] plans = new Plan[3];
        final List<Program> best = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            raws[i] = i == index ? raw : vs$raw(i);
            if (raws[i] == null || vs$isPatched(i, raws[i], variant)) continue;
            plans[i] = IrisTerrainLightingShader.plan(raws[i], compute, dither, IrisProgramLink::run);
            if (plans[i] == null) continue;
            if (plans[i].best() != null) best.add(plans[i].best());
            // Water programs often have too many varyings of their own.
            if (i == 2 && plans[i].second() != null) best.add(plans[i].second());
        }
        IrisProgramLink.begin(best);
        for (int i = 0; i < 3; i++) {
            if (raws[i] == null || vs$isPatched(i, raws[i], variant)) continue;
            final Patched patched = plans[i] == null ? new Patched(raws[i], null) : plans[i].patch(IrisProgramLink::failure);
            vs$note(vs$NAMES[i], patched.note());
            vs$raw[i] = raws[i];
            vs$aoVariant[i] = variant;
            vs$patched[i] = patched.program();
        }
        IrisProgramLink.drop();
        return vs$patched[index];
    }

    @Unique
    private boolean vs$isPatched(final int index, final Program raw, final String variant) {
        final Program cached = vs$raw[index];
        return cached != null && variant.equals(vs$aoVariant[index]) && cached.vertex() == raw.vertex()
            && cached.tessControl() == raw.tessControl() && cached.tessEval() == raw.tessEval()
            && cached.geometry() == raw.geometry() && cached.fragment() == raw.fragment();
    }

    @Unique
    private Program vs$raw(final int index) {
        vs$readingRaw = true;
        try {
            return switch (index) {
                case 0 -> vs$read(getTerrainSolidVertexShaderSource(), getTerrainSolidTessControlShaderSource(),
                    getTerrainSolidTessEvalShaderSource(), getTerrainSolidGeometryShaderSource(),
                    getTerrainSolidFragmentShaderSource());
                case 1 -> vs$read(getTerrainCutoutVertexShaderSource(), getTerrainCutoutTessControlShaderSource(),
                    getTerrainCutoutTessEvalShaderSource(), getTerrainCutoutGeometryShaderSource(),
                    getTerrainCutoutFragmentShaderSource());
                default -> vs$read(getTranslucentVertexShaderSource(), getTranslucentTessControlShaderSource(),
                    getTranslucentTessEvalShaderSource(), getTranslucentGeometryShaderSource(),
                    getTranslucentFragmentShaderSource());
            };
        } finally {
            vs$readingRaw = false;
        }
    }

    @Unique
    private static Program vs$read(final Optional<String> vertex, final Optional<String> tessControl,
        final Optional<String> tessEval, final Optional<String> geometry, final Optional<String> fragment) {
        if (vertex == null || tessControl == null || tessEval == null || geometry == null || fragment == null) {
            return null;
        }
        return new Program(vertex.orElse(null), tessControl.orElse(null), tessEval.orElse(null),
            geometry.orElse(null), fragment.orElse(null));
    }
}
