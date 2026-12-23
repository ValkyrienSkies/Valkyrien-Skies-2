package org.valkyrienskies.mod.compat.iris;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Patches any shader pack so the water outside a dry ship looks as the pack draws water, seen from inside it.
 *
 * <p>As in {@link IrisTerrainLightingShader}, nothing here depends on how a pack names or writes things. Every pack
 * decides that a pixel is seen through water by one Iris uniform, {@code isEyeInWater}, and hangs its water fog, light
 * shafts and colouring on it. In a dry hull under the sea that uniform is 0, rightly, and the pack leaves the sea
 * outside the window clear. So the full-screen programs' reads of it are handed a value of our own, per pixel: 1 where
 * the traced view ray crosses outside water ({@code vs_ExteriorWaterPath}, ExteriorFluidFog), the uniform everywhere
 * else. {@code fogColor} goes with it, since what Iris puts there under water is the water's fog colour.
 *
 * <p>The pack then fogs the whole ray, the dry stretch inside the hull included. Fog is exponential, so the pack's
 * dry and wet pictures of a pixel mix by how much of the fog the wet stretch makes up; a pixel where that matters is
 * drawn both ways and mixed.
 *
 * <p>Fluid drawn by us through the pack's water program ({@code vs_SimFluid}: water inside ships, spilled water) is
 * found the same way, by {@code mc_Entity}: the vertex shader first runs as if for a block the pack knows nothing
 * about, which places the vertex without the pack's waves but with its anti-aliasing jitter, then as what it is.
 */
public final class IrisWaterShader {
    private static final Pattern MAIN =
        Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");
    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\r\\n]*", Pattern.DOTALL);
    private static final Pattern HEADER = Pattern.compile("(?m)^[ \\t]*#[ \\t]*(?:version|extension)\\b[^\\r\\n]*(?:\\r?\\n|$)");
    private static final Pattern VERSION = Pattern.compile("(?m)^[ \\t]*#[ \\t]*version[ \\t]+(\\d+)[ \\t]*(\\w*)");
    private static final Pattern FRAG_DATA = Pattern.compile("\\bgl_FragData\\s*\\[\\s*(\\d+)\\s*\\]");
    private static final Pattern OUTPUT = Pattern.compile("(?<![\\w.])out\\s+(?:(?:lowp|mediump|highp)\\s+)?"
        + "(float|[iu]?vec[234]|u?int)\\s+([^;{}()]+);");
    private static final Pattern ENTITY = Pattern.compile("(?<![\\w.])(?:attribute|in)\\s+(vec[234])\\s+mc_Entity\\s*;");
    private static final Pattern FULL_SCREEN = Pattern.compile("(?:deferred|composite)\\d*|final");
    private static final String EYE = "isEyeInWater";
    private static final String MARKER = "vs_waterOriginalMain";

    private IrisWaterShader() {
    }

    /** Whether {@link #fullScreenVertex} and {@link #fullScreenFragment} apply to a program; they go together. */
    public static boolean isFullScreen(final String name, final String vertex, final String geometry,
        final String fragment) {
        return FULL_SCREEN.matcher(name).matches() && geometry == null && hasMain(vertex) && hasMain(fragment)
            && declaresUniform(fragment, "int", EYE) && readsInFunction(fragment, EYE);
    }

    /** Whether {@link #surfaceVertex} and {@link #surfaceFragment} apply to a program; they go together. */
    public static boolean isSurface(final String name, final String vertex, final String geometry,
        final String fragment) {
        return (name.equals("gbuffers_water") || name.equals("gbuffers_terrain") || name.equals("gbuffers_terrain_solid"))
            && geometry == null && hasMain(vertex) && hasMain(fragment)
            && ENTITY.matcher(maskComments(vertex)).find();
    }

    /** Passes on where on the screen a pixel is, whatever scale or corner of its targets the pack draws the pass to. */
    public static String fullScreenVertex(final String source) {
        if (source.contains(MARKER)) return source;
        final String code = maskComments(source);
        final Matcher version = VERSION.matcher(code);
        final boolean core = version.find() && Integer.parseInt(version.group(1)) >= 330
            && !version.group(2).equals("compatibility");
        final boolean declared = Pattern.compile("(?<![\\w.])in\\s+vec2\\s+vaUV0\\s*;").matcher(code).find();
        return wrapMain(source) + (core && !declared ? "\nin vec2 vaUV0;" : "") + """

            out vec2 vs_waterScreen;
            void main() {
                %s();
                vs_waterScreen = %s;
            }
            """.formatted(MARKER, core ? "vaUV0" : "gl_MultiTexCoord0.xy");
    }

    public static String fullScreenFragment(final String source) {
        if (source.contains(MARKER)) return source;
        String code = source;
        final boolean fogColor = declaresUniform(code, "vec3", "fogColor") && readsInFunction(code, "fogColor");
        code = replaceInFunctions(code, EYE, "vs_eyeInWater");
        if (fogColor) code = replaceInFunctions(code, "fogColor", "vs_fogColor");
        final List<String[]> outputs = colorOutputs(maskComments(code));
        final StringBuilder dry = new StringBuilder(), mix = new StringBuilder();
        for (int i = 0; i < outputs.size(); i++) {
            final String type = outputs.get(i)[0], name = outputs.get(i)[1];
            dry.append("        ").append(type).append(" vs_dry").append(i).append(" = ").append(name).append(";\n");
            mix.append("        ").append(name).append(" = mix(vs_dry").append(i).append(", ").append(name)
                .append(", vs_wetShare);\n");
        }
        final String globals = "int vs_eyeInWater;\n" + (fogColor ? "vec3 vs_fogColor;\n" : "");
        return afterHeader(wrapMain(code), globals) + """

            uniform bool vs_ExteriorFogEnabled;
            uniform sampler2D vs_ExteriorWaterPath;
            %1$sin vec2 vs_waterScreen;
            void main() {
                vs_eyeInWater = isEyeInWater;
                %2$s
                // .x the water on this pixel's view ray outside the ships' dry insides, .y the ray itself, in blocks.
                vec2 vs_path = vec2(0.0);
                if (vs_ExteriorFogEnabled && isEyeInWater == 0) {
                    ivec2 vs_size = textureSize(vs_ExteriorWaterPath, 0);
                    vs_path = texelFetch(vs_ExteriorWaterPath,
                        clamp(ivec2(vs_waterScreen * vec2(vs_size)), ivec2(0), vs_size - 1), 0).rg;
                }
                if (vs_path.x <= 0.001) {
                    %4$s();
                    return;
                }
                float vs_wetShare = (1.0 - exp(-0.1 * vs_path.x)) / (1.0 - exp(-0.1 * max(vs_path.y, vs_path.x)));
                bool vs_partly = vs_wetShare < 0.98;
                if (vs_partly) %4$s();
            %5$s    vs_eyeInWater = 1;
                %3$s
                %4$s();
                if (vs_partly) {
            %6$s    }
            }
            """.formatted(fogColor ? "uniform vec3 vs_ExteriorWaterColor;\n" : "",
                fogColor ? "vs_fogColor = fogColor;" : "", fogColor ? "vs_fogColor = vs_ExteriorWaterColor;" : "",
                MARKER, dry, mix);
    }

    public static String surfaceVertex(final String source) {
        if (source.contains(MARKER)) return source;
        final Matcher entity = ENTITY.matcher(maskComments(source));
        if (!entity.find()) throw new IllegalArgumentException("Water program does not declare mc_Entity");
        final String type = entity.group(1);
        return afterHeader(wrapMain(replaceInFunctions(source, "mc_Entity", "vs_entity")), type + " vs_entity;\n") + """

            uniform bool vs_SimFluid;
            flat out int vs_SimInterface;
            void main() {
                vs_SimInterface = int(vs_SimFluid && mc_Entity.y > 1.5);
                vec4 vs_still = vec4(0.0);
                if (vs_SimFluid) {
                    vs_entity = %1$s(-1.0);
                    %2$s();
                    vs_still = gl_Position;
                }
                vs_entity = mc_Entity;
                %2$s();
                if (vs_SimFluid) gl_Position = vs_still;
            }
            """.formatted(type, MARKER);
    }

    /** One face of the sheet between two bodies of our fluid is enough; both would blend over each other. */
    public static String surfaceFragment(final String source) {
        if (source.contains(MARKER)) return source;
        return wrapMain(source) + """

            flat in int vs_SimInterface;
            void main() {
                if (vs_SimInterface != 0 && !gl_FrontFacing) discard;
                %s();
            }
            """.formatted(MARKER);
    }

    /** The fragment shader's floating-point outputs, as {type, name}; an integer one cannot be mixed and keeps its wet value. */
    static List<String[]> colorOutputs(final String code) {
        final List<String[]> outputs = new ArrayList<>();
        final Set<String> seen = new LinkedHashSet<>();
        final Matcher data = FRAG_DATA.matcher(code);
        while (data.find()) {
            if (seen.add(data.group(1))) outputs.add(new String[] {"vec4", "gl_FragData[" + data.group(1) + "]"});
        }
        if (Pattern.compile("\\bgl_FragColor\\b").matcher(code).find()) outputs.add(new String[] {"vec4", "gl_FragColor"});
        final Matcher declared = OUTPUT.matcher(code);
        while (declared.find()) {
            if (depthAt(code, declared.start()) != 0 || !declared.group(1).matches("float|vec[234]")) continue;
            for (final String name : declared.group(2).split(",")) {
                if (!name.contains("[")) outputs.add(new String[] {declared.group(1), name.trim()});
            }
        }
        return outputs;
    }

    private static boolean hasMain(final String source) {
        return source != null && MAIN.matcher(maskComments(source)).find();
    }

    private static boolean declaresUniform(final String source, final String type, final String name) {
        return Pattern.compile("(?<![\\w.])uniform\\s+(?:(?:lowp|mediump|highp)\\s+)?" + type + "\\s+[^;]*\\b" + name + "\\b[^;]*;")
            .matcher(maskComments(source)).find();
    }

    private static boolean readsInFunction(final String source, final String name) {
        return !replaceInFunctions(source, name, name + "_").equals(source);
    }

    /** Replaces an identifier inside function bodies only, so its declaration and global initialisers keep it. */
    private static String replaceInFunctions(final String source, final String name, final String with) {
        final String code = maskComments(source);
        final StringBuilder out = new StringBuilder(code.length() + 64);
        int depth = 0;
        for (int i = 0; i < code.length(); i++) {
            final char c = code.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') depth--;
            if (depth > 0 && code.startsWith(name, i) && !isWord(code, i - 1) && !isMember(code, i)
                && !isWord(code, i + name.length())) {
                out.append(with);
                i += name.length() - 1;
            } else out.append(source.charAt(i));
        }
        return out.toString();
    }

    private static boolean isWord(final String code, final int i) {
        return i >= 0 && i < code.length() && (Character.isLetterOrDigit(code.charAt(i)) || code.charAt(i) == '_');
    }

    private static boolean isMember(final String code, final int i) {
        return i > 0 && code.charAt(i - 1) == '.';
    }

    private static int depthAt(final String code, final int end) {
        int depth = 0;
        for (int i = 0; i < end; i++) {
            if (code.charAt(i) == '{') depth++;
            else if (code.charAt(i) == '}') depth--;
        }
        return depth;
    }

    private static String wrapMain(final String source) {
        final Matcher main = MAIN.matcher(maskComments(source));
        if (!main.find()) throw new IllegalArgumentException("Shader has no main function");
        return source.substring(0, main.start()) + "void " + MARKER + "() {" + source.substring(main.end());
    }

    /** Puts globals first in the shader, after the directives that have to precede any code. */
    private static String afterHeader(final String source, final String globals) {
        final Matcher header = HEADER.matcher(maskComments(source));
        int end = 0;
        while (header.find()) end = header.end();
        return source.substring(0, end) + globals + source.substring(end);
    }

    /**
     * The source with its comments blanked out, character for character, to find code in. The edits go into the source
     * itself: Iris reads directives such as {@code RENDERTARGETS} out of comments, from what these patches return.
     */
    private static String maskComments(final String source) {
        final StringBuilder masked = new StringBuilder(source);
        final Matcher comment = COMMENTS.matcher(source);
        while (comment.find()) {
            for (int i = comment.start(); i < comment.end(); i++) {
                final char c = source.charAt(i);
                if (c != '\n' && c != '\r') masked.setCharAt(i, ' ');
            }
        }
        return masked.toString();
    }
}
