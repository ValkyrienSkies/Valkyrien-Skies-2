package org.valkyrienskies.mod.compat.iris;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.valkyrienskies.mod.compat.iris.IrisTerrainLightingShader.Carrier;

/**
 * Finds out what a shader pack's vertex shader makes of the light coordinate, by running it: what Iris hands the pack's
 * shaders is Minecraft's light, but the pack passes it on to its fragment shader under a name, in a place and on a scale of
 * its own. With every pair of light levels put in, whatever comes out says which outputs carry them, and how. A light worked
 * out for a fragment can then be put in place of the vertices' one, whatever pack it is.
 */
public final class IrisLightCoords {
    /** Block and sky light levels, 0 to 15 each: one vertex for every pair. */
    static final int LEVELS = 16, VERTICES = LEVELS * LEVELS;

    /** Runs a vertex shader; IrisProgramLink.run in the game. */
    public interface Runner {
        /**
         * @param outputs    the names of what to keep of each vertex, one after the other
         * @param components how many numbers that is
         * @return their values, vertex by vertex
         * @throws IllegalStateException when the driver does not take it, with its reason
         */
        float[] run(String vertexSource, List<String> outputs, int components, int vertices);
    }

    /** One component of an output against the level of one of the two lights: {@code clamp(slope * level + offset, low, high)}. */
    public record Response(float slope, float offset, float low, float high) {
        float at(final float level) {
            return Math.max(low, Math.min(high, slope * level + offset));
        }
    }

    /** An output with light in it: for each of its components the block light's part and the sky light's, or null for none. */
    public record LightCarrier(Carrier carrier, Response[] block, Response[] sky) {
        /** The same light as the next stage passes it on. */
        LightCarrier as(final Carrier other) {
            return new LightCarrier(other, block, sky);
        }
    }

    /** An output and what the driver calls it. */
    record Output(Carrier carrier, String name) {
    }

    /** The outputs with light in them, and if there are none why not. */
    public record Found(List<LightCarrier> carriers, String problem) {
    }

    private static final Pattern PLAIN = Pattern.compile(
        "(?<![\\w.])((?:layout\\s*\\([^)]*\\)\\s*)?(?:(?:flat|smooth|noperspective|centroid|invariant|sample)\\s+)*)out\\s+"
            + "(float|vec[234])\\s+([^;{}]+);");
    private static final Pattern BLOCK = Pattern.compile("(?<![\\w.])out\\s+([A-Za-z_]\\w*)\\s*\\{([^}]*)\\}\\s*([A-Za-z_]\\w*)?\\s*;");
    private static final Pattern MEMBER = Pattern.compile(
        "((?:(?:flat|smooth|noperspective|centroid|invariant|sample)\\s+)*)(float|vec[234])\\s+([A-Za-z_]\\w*)\\s*;");

    private static final Pattern LIGHTMAP_MATRIX = Pattern.compile("\\buniform\\s+mat4\\s+iris_LightmapTextureMatrix\\s*;");

    private IrisLightCoords() {
    }

    public static Found find(final String vertexSource, final Runner runner) {
        final List<Output> outputs = outputs(vertexSource);
        if (outputs.isEmpty()) return new Found(List.of(), "its vertex shader has no smooth outputs");
        int stride = 0, at = 0;
        for (final Output output : outputs) stride += output.carrier().components();
        final float[] values;
        try {
            values = runner.run(probe(vertexSource), outputs.stream().map(Output::name).toList(), stride, VERTICES);
        } catch (final IllegalStateException e) {
            return new Found(List.of(), "its vertex shader does not run by itself: " + e.getMessage());
        }
        final List<LightCarrier> found = new ArrayList<>();
        boolean block = false, sky = false, curved = false;
        for (final Output output : outputs) {
            final int size = output.carrier().components();
            final LightCarrier carrier = new LightCarrier(output.carrier(), new Response[size], new Response[size]);
            boolean any = false;
            for (int c = 0; c < size; c++, at++) {
                final float[] ofBlock = new float[LEVELS], ofSky = new float[LEVELS];
                if (!split(values, at, stride, ofBlock, ofSky)) continue;
                carrier.block()[c] = fit(ofBlock);
                carrier.sky()[c] = fit(ofSky);
                curved |= carrier.block()[c] == null && varies(ofBlock) || carrier.sky()[c] == null && varies(ofSky);
                block |= carrier.block()[c] != null;
                sky |= carrier.sky()[c] != null;
                any |= carrier.block()[c] != null || carrier.sky()[c] != null;
            }
            if (any) found.add(carrier);
        }
        if (block && sky) return new Found(found, null);
        return new Found(List.of(), "its vertex shader passes " + (block ? "sky light" : sky ? "block light" : "light")
            + (curved ? " on by a curve" : " on to no output"));
    }

    /** The smooth float outputs that something is written to: the driver keeps no others. */
    static List<Output> outputs(final String vertexSource) {
        final String code = IrisTerrainLightingShader.stripComments(vertexSource);
        final List<Output> outputs = new ArrayList<>();
        final Matcher plain = PLAIN.matcher(code);
        while (plain.find()) {
            final String[] names = plain.group(3).split(",");
            // A function's parameters look like this up to here.
            boolean declaration = true;
            for (final String name : names) declaration &= name.trim().matches("[A-Za-z_]\\w*(\\s*\\[[^\\]]*\\])?");
            if (!declaration || plain.group(1).contains("flat")) continue;
            for (final String name : names) {
                if (!name.contains("[") && isWritten(code, name.trim())) {
                    outputs.add(new Output(new Carrier(null, name.trim(), plain.group(2)), name.trim()));
                }
            }
        }
        final Matcher block = BLOCK.matcher(code);
        while (block.find()) {
            final Matcher member = MEMBER.matcher(block.group(2));
            while (member.find()) {
                final String written = block.group(3) == null ? member.group(3) : block.group(3) + "." + member.group(3);
                if (!member.group(1).contains("flat") && isWritten(code, written)) {
                    outputs.add(new Output(new Carrier(block.group(1), member.group(3), member.group(2)),
                        block.group(3) == null ? member.group(3) : block.group(1) + "." + member.group(3)));
                }
            }
        }
        return outputs;
    }

    private static boolean isWritten(final String code, final String name) {
        return Pattern.compile("(?<![\\w.])" + Pattern.quote(name).replace(".", "\\E\\s*\\.\\s*\\Q")
            + "\\s*(?:\\.\\s*\\w+\\s*)?[-+*/]?=(?!=)").matcher(code).find();
    }

    /** The vertex shader with the light coordinates of vertex n being n's block and sky level. */
    static String probe(final String vertexSource) {
        // Iris's stand-in for gl_TextureMatrix[1], which it never changes (BuiltinReplacementUniforms): half a level more, of 256.
        final String source = LIGHTMAP_MATRIX.matcher(IrisTerrainLightingShader.stripComments(vertexSource)).replaceAll(
            "const mat4 iris_LightmapTextureMatrix = mat4(vec4(0.00390625, 0.0, 0.0, 0.0), vec4(0.0, 0.00390625, 0.0, 0.0), "
                + "vec4(0.0, 0.0, 0.00390625, 0.0), vec4(0.03125, 0.03125, 0.03125, 1.0));");
        return IrisTerrainLightingShader.wrapVertInit(source, "vs_irisProbedVertInit", """

            void _vert_init() {
                vs_irisProbedVertInit();
                _vert_tex_light_coord = ivec2(gl_VertexID %% %1$d, gl_VertexID / %1$d) * 16;
            }
            """.formatted(LEVELS));
    }

    /**
     * What each light by itself does to the component at {@code at}. False where they do not simply add up: that is some
     * colour the pack lights at the vertex, and no light coordinate.
     */
    private static boolean split(final float[] values, final int at, final int stride, final float[] block, final float[] sky) {
        for (int i = 0; i < LEVELS; i++) {
            block[i] = values[i * stride + at];
            sky[i] = values[i * LEVELS * stride + at];
        }
        final float tolerance = 1.0e-3f * (range(block) + range(sky)) + 1.0e-6f;
        for (int i = 0; i < VERTICES; i++) {
            final float value = values[i * stride + at];
            if (!(Math.abs(value - block[i % LEVELS] - sky[i / LEVELS] + block[0]) <= tolerance)) return false;
        }
        return true;
    }

    private static float range(final float[] values) {
        float low = values[0], high = values[0];
        for (final float value : values) {
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        return high - low;
    }

    private static boolean varies(final float[] values) {
        return range(values) > 1.0e-5f;
    }

    /** The line, held between two ends, that goes through the values of all levels; null when none does, or they do not vary. */
    static Response fit(final float[] values) {
        if (!varies(values)) return null;
        // The steepest step is on the line; the ones beside the ends can be partly over them.
        int steepest = 0;
        for (int i = 0; i < LEVELS - 1; i++) {
            if (Math.abs(values[i + 1] - values[i]) > Math.abs(values[steepest + 1] - values[steepest])) steepest = i;
        }
        final float slope = values[steepest + 1] - values[steepest];
        float low = values[0], high = values[0];
        for (final float value : values) {
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        final Response line = new Response(slope, values[steepest] - slope * steepest, low, high);
        for (int i = 0; i < LEVELS; i++) {
            // A fiftieth of a level's worth off at most, were it all of the range.
            if (Math.abs(line.at(i) - values[i]) > 0.02f * (high - low)) return null;
        }
        return line;
    }

    /** Statements that put the light of {@code to} into a copy of a carrier that has that of {@code from}, both vec2 of levels. */
    static String relight(final LightCarrier carrier, final String copy, final String from, final String to) {
        final StringBuilder out = new StringBuilder();
        for (int c = 0; c < carrier.block().length; c++) {
            final String component = carrier.block().length == 1 ? copy : copy + "." + "xyzw".charAt(c);
            append(out, component, carrier.block()[c], from + ".x", to + ".x");
            append(out, component, carrier.sky()[c], from + ".y", to + ".y");
        }
        return out.toString();
    }

    private static void append(final StringBuilder out, final String component, final Response r, final String from, final String to) {
        if (r == null) return;
        out.append(component).append(" += vs_irisLightStep(vec4(").append(r.slope()).append(", ").append(r.offset()).append(", ")
            .append(r.low()).append(", ").append(r.high()).append("), ").append(from).append(", ").append(to).append(");\n");
    }

    /** What {@link #relight}'s statements call. No step at all where the levels are the same, to the bit. */
    static final String RELIGHT_SUPPORT = """
        float vs_irisLightStep(vec4 line, float from, float to) {
            return clamp(line.x * to + line.y, line.z, line.w) - clamp(line.x * from + line.y, line.z, line.w);
        }
        """;
}
