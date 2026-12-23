package org.valkyrienskies.mod.compat.iris;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.iris.IrisLightCoords.LightCarrier;
import org.valkyrienskies.mod.compat.sodium.shader.VsShaderSource;

/**
 * Patches a shader pack's Sodium terrain programs (as Iris/Oculus hands them to Sodium) so ships and the terrain
 * around them get the VS lighting features that the VS chunk programs give everything when no pack is active.
 *
 * <p>The light and the ship AO are the VS chunk shaders' own code, not a likeness of it: include/ship_light.glsl,
 * vs_ship_shade.glsl and vs_ship_ao.glsl, in the same two halves. The vertex half finds the ships that matter to a triangle,
 * the fragment half lights its own point. Only what is around them is a pack's:
 *
 * <p>Nothing here depends on how a pack names its variables. Iris's Sodium transform gives every terrain vertex
 * shader a {@code _vert_init()} that decodes the vertex, and every pack reads its lightmap coordinate, colour and
 * position through what it sets. So the vertex patch wraps {@code _vert_init()}, where it runs the vertex halves (with
 * Iris's {@code iris_Normal}) and multiplies the biome tint of its place in the world into a ship quad that takes one (the
 * mesher marks those vertices, see VsVertexFlagPacker.packIrisColor).
 *
 * <p>The fragment patch then changes what the pack's fragment shader is handed. A pack's own outputs are its own
 * format (Eclipse packs two values into each channel of target 0; scaling that scrambled the decoded chroma), and its
 * lighting is its own style, so both are left alone:
 * <ul>
 *   <li>Light goes in where the pack passes its light coordinate through, which {@link IrisLightCoords} finds out by running its
 *       vertex shader: every read of it is of a copy with this fragment's light in place of the vertices'.</li>
 *   <li>AO is multiplied into the vertex colour, followed from {@code _vert_color} through the vertex shader's assignments to
 *       the outputs that carry it ({@link #colorCarriers}); every read of those is of a copy as well.</li>
 * </ul>
 *
 * <p>Tessellation and geometry stages in between {@link #relay} the varyings. A program with no room for them, or whose light
 * cannot be found, gets the AO, or both, worked out at the vertices by the same code instead; see {@link Plan#patch}.
 */
public final class IrisTerrainLightingShader {
    private static final Pattern MAIN =
        Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");
    private static final Pattern VERT_INIT =
        Pattern.compile("\\bvoid\\s+_vert_init\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");
    private static final Pattern COMMENTS =
        Pattern.compile("/\\*.*?\\*/|//[^\\r\\n]*", Pattern.DOTALL);
    private static final String VERTEX_MARKER = "vs_irisVertInitBase";
    private static final String PER_FRAGMENT_MARKER = "vs_irisAoPerFragment";
    private static final String FRAGMENT_MARKER = "vs_irisTerrainOriginalMain";
    private static final String SOURCE_COLOR = "_vert_color";
    private static final String BIOME_SUPPORT = VsShaderSource.load("include/iris_terrain_biome.glsl");
    // The light, both stages, as the VS chunk shaders import it.
    private static final String FLOOD_SECTIONS = VsShaderSource.load("include/vs_flood_sections.glsl");
    private static final String SHIP_SHADE = VsShaderSource.load("include/vs_ship_shade.glsl");
    private static final String SHIP_LIGHT = VsShaderSource.load("include/ship_light.glsl");
    private static final String WORLD_LIGHT = VsShaderSource.load("include/world_light.glsl");
    // Ship AO, both stages, as the VS chunk shaders import it.
    private static final String SHIP_AO =
        VsShaderSource.load("include/vs_ship_ao.glsl");

    /**
     * Carries the include's one scalar varying in the world position's spare component. A pack's own varyings can leave
     * so few slots that the linker has to put a scalar of ours and one of the pack's into the same one, which fails when
     * one is flat and the other smooth (Bliss's gbuffers_water, with its HELD_ITEM_BRIGHTNESS).
     */
    private static final String PACKED_VERTEX_AO = "#define v_VsAoVertex vs_irisTerrainFromOrigin.w\n";

    // The per-vertex fallback's AO: the include's per-vertex tier at every distance, crowd or not.
    private static final String PER_VERTEX_AO = """
        // Ship AO in [0.4, 1] at a vertex, as the VS chunk shaders' per-vertex tier works it out.
        float vs_irisShipAo(vec3 worldPos, vec3 normal, int selfShip) {
            ivec3 slotRun;
            bvec3 slotContended;
            bool crowdNear;
            vsao_pickSlots(worldPos, normal, selfShip, slotRun, slotContended, crowdNear);
            return any(greaterThanEqual(slotRun, ivec3(0))) ? vsao_vertexAo(worldPos, normal, selfShip, slotRun) : 1.0;
        }
        """;

    /**
     * ship_light.glsl's features. Whether ships light anything, and take the world's light, are uniforms here
     * (IrisTerrainLightingState): a pack's programs are only made when the pack is loaded. flood: there are compute shaders.
     */
    private static String lightDefines(final boolean flood) {
        return "#define VS_DYNAMIC_LIGHT\n#define VS_SHIP_ON_SHIP\n" + (flood ? "#define VS_FLOOD_GRID\n" : "");
    }

    private static final String BOTH_LIGHTS = "#define VS_LIGHT_TERRAIN\n#define VS_LIGHT_SHIP\n";
    /** vs_ship_shade.glsl's smooth varying, in the same one as the light the pack was given. */
    private static final String PACKED_SHADE_FLOOD =
        "#define VS_SHADE_FLOOD_DECLARED\n#define v_VsShadeFlood vs_irisLightGiven.zw\n";

    /** The light of a point, in levels, from what the pack was given or would be; one place for the terrain and the ships. */
    private static final String LIGHT_AT = """
        // worldAo: less than 0 where the world's blocks give this no AO. fromWorld, fromShips: for the debug paint.
        vec2 vs_irisLightAt(vec2 given, vec3 fromOrigin, vec3 normal, out float worldAo, out float fromWorld, out float fromShips) {
            vec2 ships = vs_lightOfShips(u_VsRenderingShip != 0 ? 15.0 : given.y, fromOrigin, u_VsRenderOrigin, normal);
            if (u_VsRenderingShip != 0) {
                return vs_shipLight(given, ships, fromOrigin, u_VsRenderOrigin, normal, u_VsDynamicShipLighting != 0,
                    worldAo, fromWorld, fromShips);
            }
            worldAo = -1.0;
            fromWorld = given.x;
            return vs_terrainLight(given, ships, fromOrigin, u_VsRenderOrigin, normal, fromShips);
        }

        // The VS chunk shaders' light debug paint (debugFloodPaint), as a colour for the pack to show unlit: .a 1 paints
        // .rgb, 2 paints it with the ship AO here as green. World terrain paints 1, or 2 for anything above, ships
        // from 3, as 4 at exactly 4 and as 3 otherwise.
        vec4 vs_irisDebugPaint(float given, float fromWorld, float fromShips) {
            vec3 levels = clamp(vec3(given, fromWorld, fromShips) / 15.0, 0.0, 1.0);
            if (u_VsRenderingShip == 0) {
                return u_VsDebugPaint <= 0 ? vec4(0.0) : vec4(u_VsDebugPaint == 1 ? 0.0 : levels.x, levels.z, 0.0, 1.0);
            }
            if (u_VsDebugPaint < 3) return vec4(0.0);
            return u_VsDebugPaint == 4 ? vec4(levels.z, 0.0, 0.2, 2.0) : vec4(levels.xy, 0.2, 1.0);
        }
        """;

    /** The defines that pick the include's variant: merging (VSGameConfig.shipAoMerging) and the LOD transition. */
    private static String aoDefines(final boolean dither) {
        return switch (VSGameConfig.CLIENT.getShipAoMerging()) {
            case EXACT -> "";
            case FAST -> "#define VS_AO_MERGE_FAST\n";
            case OFF -> "#define VS_NO_AO_MERGE\n";
        } + (dither ? "#define VS_AO_LOD_DITHER\n" : "");
    }

    /**
     * Whether ship AO dithers between its distance tiers (VSGameConfig.shipAoLodTransition): forced either way, or
     * under AUTO, whether the active pack has temporal anti-aliasing on to blend the dither.
     */
    public static boolean dithersLod() {
        return switch (VSGameConfig.CLIENT.getShipAoLodTransition()) {
            case DITHER -> true;
            case CROSSFADE -> false;
            case AUTO -> IrisCompat.shaderPackUsesTaa();
        };
    }

    // Taint tracking over a vertex shader: assignments (plain or compound, declarations included) whose target is
    // an identifier or member access, optionally indexed and swizzled.
    private static final Pattern ASSIGNMENT = Pattern.compile(
        "(?<![\\w.])([A-Za-z_]\\w*(?:\\s*\\.\\s*[A-Za-z_]\\w*){0,2})\\s*(?:\\[[^\\]]*\\]\\s*)?"
            + "([-+*/]?=)(?!=)([^;{}]*);");
    private static final Pattern SWIZZLE = Pattern.compile("[xyzwrgbastpq]{1,4}");
    private static final String QUALIFIERS =
        "(?:layout\\s*\\([^)]*\\)\\s*)?(?:(?:flat|smooth|noperspective|centroid|invariant|sample)\\s+)*";
    private static final Pattern PLAIN_OUTPUT =
        Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+(vec[34])\\s+([^;{}]+);");
    private static final Pattern BLOCK_OUTPUT =
        Pattern.compile("(?<![\\w.])out\\s+([A-Za-z_]\\w*)\\s*\\{([^}]*)\\}\\s*([A-Za-z_]\\w*)?\\s*;");
    private static final Pattern BLOCK_MEMBER = Pattern.compile(
        "(?:(?:flat|smooth|noperspective|centroid|invariant|sample)\\s+)*(vec[34]|[A-Za-z_]\\w*)\\s+([A-Za-z_]\\w*)\\s*;");

    /**
     * A vertex output that the pack's vertex colour or light coordinate reaches: a plain varying ({@code block} null) or a
     * member of an output interface block.
     */
    public record Carrier(String block, String name, String type) {
        int components() {
            return type.equals("float") ? 1 : type.charAt(3) - '0';
        }
    }

    /** How much of the lighting a program does per fragment; the rest of it is done per vertex. flood: see lightDefines. */
    public record Mode(boolean fragmentAo, boolean fragmentLight, boolean flood, boolean dither) {
        boolean perFragment() {
            return fragmentAo || fragmentLight;
        }
    }
    // Iris binds iris_Normal on every terrain program but only declares it when the pack reads gl_Normal, and then
    // among the pack's declarations, below _vert_init. The vertex patch moves it up to where it needs it.
    private static final Pattern NORMAL_INPUT = Pattern.compile("\\bin\\s+vec3\\s+iris_Normal\\s*;");

    private IrisTerrainLightingShader() {
    }

    /** Whether {@link #vertex} can patch this source: Iris's Sodium transform output, with a main. */
    public static boolean canPatchVertex(final String source) {
        if (source == null) return false;
        final String code = stripComments(source);
        return MAIN.matcher(code).find() && VERT_INIT.matcher(code).find();
    }

    /** Whether a vertex source has already been through {@link #vertex}. */
    public static boolean isPatchedVertex(final String source) {
        return source != null && source.contains(VERTEX_MARKER);
    }

    /** Whether a vertex source was patched for the fragment half of ship AO; see {@link #vertex}. */
    public static boolean isPerFragmentVertex(final String source) {
        return source != null && source.contains(PER_FRAGMENT_MARKER);
    }

    /**
     * A terrain vertex shader (comments stripped) with its {@code _vert_init()} under another name and {@code addition}, which
     * defines a new one, right behind it: before anything that calls it, however many times main has been wrapped (the fluid
     * occlusion patch wraps it too).
     */
    static String wrapVertInit(final String source, final String name, final String addition) {
        String code = stripComments(source);
        final Matcher init = VERT_INIT.matcher(code);
        if (!init.find()) throw new IllegalArgumentException("Iris terrain vertex shader has no _vert_init()");
        code = code.substring(0, init.start()) + "void " + name + "() {" + code.substring(init.end());
        final int insertAt = closingBrace(code, code.indexOf('{', init.start())) + 1;
        return code.substring(0, insertAt) + addition + code.substring(insertAt);
    }

    /**
     * @param varyingSuffix appended to the names of the varyings for {@link #fragment}, for a program whose next stage is a
     *                      tessellation or geometry stage that {@link #relay}s them on under their plain names
     */
    public static String vertex(final String source, final Mode mode, final String varyingSuffix) {
        if (isPatchedVertex(source)) return source;
        final boolean light = mode.fragmentLight(), ao = mode.fragmentAo();
        final StringBuilder out = new StringBuilder("""

            in vec3 iris_Normal;

            vec4 getVertexPosition();
            vec3 _get_draw_translation(uint pos);
            uniform vec3 u_VsCameraFromOrigin;
            uniform int u_VsRenderingShip;
            uniform int u_VsDynamicShipLighting;
            uniform int u_VsDynamicShipBiome;
            uniform mat4 u_VsLocalToWorld;
            uniform ivec3 u_VsRenderOrigin;
            uniform int u_VsSelfShipIndex;
            uniform int u_VsDebugPaint;
            """);
        if (mode.perFragment()) out.append("out vec4 vs_irisTerrainFromOrigin;\nflat out vec4 vs_irisTerrainNormal;\n");
        if (light) out.append("out vec4 vs_irisLightGiven;\n");
        out.append(aoDefines(mode.dither())).append("#define VS_AO_VERTEX\n");
        if (ao) out.append("const int ").append(PER_FRAGMENT_MARKER).append(" = 1;\n").append(PACKED_VERTEX_AO);
        else out.append("#define VS_AO_NO_VARYINGS\n");
        out.append(SHIP_AO).append(ao ? "" : PER_VERTEX_AO);
        out.append(lightDefines(mode.flood()));
        if (mode.flood()) {
            out.append(FLOOD_SECTIONS).append("#define VS_SHADE_VERTEX\n")
                .append("#define VSF_DEFICIT_AT(p, n) (u_VsRenderingShip != 0 ? vsf_deficitShip(p, n) : vsf_deficitVanilla(p, n))\n")
                .append(light ? PACKED_SHADE_FLOOD : "#define VS_SHADE_NO_VARYINGS\n").append(SHIP_SHADE);
        }
        out.append(light ? WORLD_LIGHT : BOTH_LIGHTS + SHIP_LIGHT + LIGHT_AT).append(BIOME_SUPPORT);
        out.append("""

            void _vert_init() {
                %s();
                bool vsShip = u_VsRenderingShip != 0;
                // From the render origin, the camera's block: small and exact however far out the camera is.
                vec3 vsFromOrigin = vsShip
                    ? (u_VsLocalToWorld * vec4(_vert_position + _get_draw_translation(_draw_id) + u_RegionOffset, 1.0)).xyz
                    : getVertexPosition().xyz + u_VsCameraFromOrigin;
                vec3 vsWorldPos = vsFromOrigin + vec3(u_VsRenderOrigin);
                vec3 vsWorldNormal = vsShip ? mat3(u_VsLocalToWorld) * iris_Normal : iris_Normal;
                vsWorldNormal = dot(vsWorldNormal, vsWorldNormal) > 1e-8 ? normalize(vsWorldNormal) : vec3(0.0, 1.0, 0.0);
                // A light-emitting block, which vanilla never gives AO: the mesher marks it R LSB set, B LSB clear
                // (VsVertexFlagPacker.packIrisColor).
                uvec3 vsMarker = uvec3(_vert_color.rgb * 255.0 + 0.5) & 1u;
                bool vsTakesAo = vsMarker.r == 0u || vsMarker.b != 0u;
                // A light coordinate here is 16 for a level.
                vec2 vsGiven = vec2(_vert_tex_light_coord) / 16.0;
            """.formatted(VERTEX_MARKER));
        if (mode.flood()) {
            out.append("""
                    vsf_emitShade(vsFromOrigin, u_VsRenderOrigin, vsWorldNormal, vsShip ? 15.0 : vsGiven.y,
                        vsShip ? u_VsSelfShipIndex : -1);
                """);
        }
        if (light) {
            out.append("""
                    // The fragment stage lights. The sky over the shipyard is always open, though, and the pack may do something
                    // with the light at the vertex too, like let leaves wave, so a ship has the sky light of its place here already.
                    VsLightAo vsWorldLight;
                    if (vsShip && u_VsDynamicShipLighting != 0 && vs_lightSmooth(vsWorldPos, vsWorldNormal, vsWorldLight)) {
                        _vert_tex_light_coord.y = int(vsWorldLight.light.y * 16.0 + 0.5);
                        vsGiven.y = float(_vert_tex_light_coord.y) / 16.0;
                    }
                    vs_irisLightGiven.xy = vsGiven;
                """);
        } else {
            out.append("""
                    float vsWorldAo, vsFromWorld, vsFromShips;
                    vec2 vsLight = vs_irisLightAt(vsGiven, vsFromOrigin, vsWorldNormal, vsWorldAo, vsFromWorld, vsFromShips);
                    vec4 vsPaint = vs_irisDebugPaint(vsGiven.x, vsFromWorld, vsFromShips);
                    _vert_tex_light_coord = vsPaint.a > 0.0 ? ivec2(240) : ivec2(vsLight * 16.0 + 0.5);
                """);
        }
        out.append("""

                if (vsShip && u_VsDynamicShipBiome != 0 && vsMarker.b != 0u) {
                    int vsResolver = int(vsMarker.r | (vsMarker.g << 1u));
                    _vert_color.rgb *= vs_irisBiomeColorAt(vsWorldPos, vsResolver - 1);
                }
                float vsAo = 1.0;
            """);
        if (!light) out.append("    if (vsTakesAo && vsWorldAo >= 0.0) vsAo = vsWorldAo;\n");
        if (!ao) {
            out.append("""
                    if (vsTakesAo && u_VsShipOccluderCount > 0) {
                        vsAo = max(0.4, vsAo - (1.0 - vs_irisShipAo(vsWorldPos, vsWorldNormal, u_VsSelfShipIndex)));
                    }
                """);
        }
        out.append(light ? "    _vert_color.rgb *= vsAo;\n" : """
                _vert_color.rgb = vsPaint.a > 1.5 ? vec3(vsPaint.r, vsAo, vsPaint.b)
                    : vsPaint.a > 0.5 ? vsPaint.rgb : _vert_color.rgb * vsAo;
            """);
        if (mode.perFragment()) {
            out.append("""
                    // The fragment half takes the same normal the vertex half picked its candidates with.
                    vs_irisTerrainFromOrigin.xyz = vsFromOrigin;
                    vs_irisTerrainNormal = vec4(vsWorldNormal, vsTakesAo ? 1.0 : 0.0);
                """);
        }
        out.append(ao ? "    vsao_emit(vsTakesAo, vsWorldPos, vsWorldNormal, u_VsSelfShipIndex);\n"
            : mode.perFragment() ? "    vs_irisTerrainFromOrigin.w = 1.0;\n" : "").append("}\n");
        return wrapVertInit(NORMAL_INPUT.matcher(stripComments(source)).replaceAll(" "), VERTEX_MARKER,
            renameVaryings(out.toString(), varyingSuffix));
    }

    /**
     * The vec3/vec4 outputs of a vertex shader that the vertex colour reaches: {@code _vert_color} followed through
     * every assignment, locals and swizzles included, to a fixpoint. Flow-insensitive, so it can only err towards
     * more carriers, and a carrier is only ever an output that some of the vertex colour went into.
     */
    public static List<Carrier> colorCarriers(final String vertexSource) {
        final String code = stripComments(vertexSource);
        final List<String[]> assignments = new ArrayList<>();
        final Matcher assignment = ASSIGNMENT.matcher(code);
        while (assignment.find()) {
            assignments.add(new String[] {target(assignment.group(1)), assignment.group(3)});
        }
        final Set<String> tainted = new LinkedHashSet<>();
        tainted.add(SOURCE_COLOR);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (final String[] a : assignments) {
                if (!tainted.contains(a[0]) && mentionsAny(a[1], tainted)) {
                    tainted.add(a[0]);
                    grew = true;
                }
            }
        }

        final List<Carrier> carriers = new ArrayList<>();
        final Matcher plain = PLAIN_OUTPUT.matcher(code);
        while (plain.find()) {
            for (final String declarator : plain.group(2).split(",")) {
                final String name = declarator.trim().replaceAll("\\s*\\[.*", "");
                if (tainted.contains(name)) carriers.add(new Carrier(null, name, plain.group(1)));
            }
        }
        final Matcher block = BLOCK_OUTPUT.matcher(code);
        while (block.find()) {
            final Matcher member = BLOCK_MEMBER.matcher(block.group(2));
            while (member.find()) {
                // An anonymous block's members are written by their bare names.
                final String written = block.group(3) == null ? member.group(2) : block.group(3) + "." + member.group(2);
                if (member.group(1).matches("vec[34]") && tainted.contains(written)) {
                    carriers.add(new Carrier(block.group(1), member.group(2), member.group(1)));
                }
            }
        }
        return carriers;
    }

    /**
     * Wraps the pack's fragment {@code main()} so that every read of a carrier (see {@link #colorCarriers} and
     * {@link IrisLightCoords}) is of a copy, made before the pack's main runs, that has this fragment's ship AO or light in.
     * Of a colour only RGB: alpha is the pack's (cutout, translucency).
     *
     * @param colors the outputs of the stage before that carry the vertex colour
     * @param lights those that carry the light coordinate
     * @throws IllegalStateException when the fragment shader reads none of the ones it is to change: then nothing the AO or
     *                               the light could be applied to reaches it, and silently going without would hide why
     */
    public static String fragment(final String source, final Mode mode, final List<Carrier> colors,
        final List<LightCarrier> lights) {
        if (source.contains(FRAGMENT_MARKER)) return source;
        String code = stripComments(source);
        final Map<Carrier, LightCarrier> changed = new LinkedHashMap<>();
        for (final Carrier color : colors) changed.put(color, null);
        if (mode.fragmentLight()) for (final LightCarrier light : lights) changed.put(light.carrier(), light);
        final StringBuilder setup = new StringBuilder();
        final Set<String> copies = new LinkedHashSet<>();
        boolean readsColor = false, readsLight = false;
        for (final Map.Entry<Carrier, LightCarrier> entry : changed.entrySet()) {
            final Carrier carrier = entry.getKey();
            final Matcher declaration;
            final String read, access;
            if (carrier.block() == null) {
                // One of several names in a declaration, perhaps.
                declaration = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "in\\s+" + carrier.type()
                    + "\\s+(?:\\w+\\s*,\\s*)*" + Pattern.quote(carrier.name()) + "\\s*(?:,\\s*\\w+\\s*)*;").matcher(code);
                if (!declaration.find()) continue;
                access = carrier.name();
                read = "(?<![\\w.])" + Pattern.quote(carrier.name()) + "\\b";
            } else {
                declaration = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "in\\s+" + Pattern.quote(carrier.block())
                    + "\\s*\\{[^}]*\\}\\s*([A-Za-z_]\\w*)?\\s*;").matcher(code);
                if (!declaration.find()) continue;
                // An anonymous block's members are read by their bare names; a member access is someone else's.
                final String instance = declaration.group(1);
                access = instance == null ? carrier.name() : instance + "." + carrier.name();
                read = instance == null
                    ? "(?<![\\w.])" + Pattern.quote(carrier.name()) + "\\b"
                    : "(?<![\\w.])" + Pattern.quote(instance) + "\\s*\\.\\s*" + Pattern.quote(carrier.name()) + "\\b";
            }
            final String after = code.substring(declaration.end());
            if (!Pattern.compile(read).matcher(after).find()) continue;
            final String copy = "vs_irisCopy" + copies.size();
            copies.add(copy);
            code = code.substring(0, declaration.end()) + "\n" + carrier.type() + " " + copy + ";\n"
                + after.replaceAll(read, copy);
            setup.append(copy).append(" = ").append(access).append(";\n");
            if (colors.contains(carrier)) {
                readsColor = true;
                setup.append(copy).append(".rgb = vs_irisColor(").append(copy).append(".rgb, vsAo, vsPaint);\n");
            }
            if (entry.getValue() != null) {
                readsLight = true;
                setup.append(IrisLightCoords.relight(entry.getValue(), copy, "vsGiven", "vsLight"));
            }
        }
        if (mode.fragmentAo() && !readsColor) {
            throw new IllegalStateException("Shader pack terrain fragment shader reads none of the outputs its vertex "
                + "shader passes the vertex colour through, so ship AO has nothing to apply to");
        }
        if (mode.fragmentLight() && !readsLight) {
            throw new IllegalStateException("Shader pack terrain fragment shader reads none of the outputs its vertex "
                + "shader passes the light coordinate through, so ships' light has nothing to apply to");
        }
        // A global initialised from a carrier (Amethyst: "vec4 glColor = glColorRaw;" at file scope) is evaluated
        // before main, so before the copies above hold anything: its initialisation moves to after them.
        final StringBuilder late = new StringBuilder();
        code = deferGlobalInitializers(code, new LinkedHashSet<>(copies), late);
        setup.append(late);
        final Matcher main = MAIN.matcher(code);
        if (!main.find()) throw new IllegalArgumentException("Iris terrain fragment shader has no main function");
        final StringBuilder out = new StringBuilder(main.replaceFirst("void " + FRAGMENT_MARKER + "() {")).append("""

            in vec4 vs_irisTerrainFromOrigin;
            flat in vec4 vs_irisTerrainNormal;
            uniform ivec3 u_VsRenderOrigin;
            uniform int u_VsSelfShipIndex;
            """);
        if (mode.fragmentAo()) out.append(aoDefines(mode.dither())).append(PACKED_VERTEX_AO).append(SHIP_AO);
        if (mode.fragmentLight()) {
            out.append("""
                in vec4 vs_irisLightGiven;
                uniform int u_VsRenderingShip;
                uniform int u_VsDynamicShipLighting;
                uniform int u_VsDebugPaint;
                """).append(lightDefines(mode.flood())).append(BOTH_LIGHTS);
            if (mode.flood()) out.append(FLOOD_SECTIONS).append(PACKED_SHADE_FLOOD).append(SHIP_SHADE);
            out.append(SHIP_LIGHT).append(LIGHT_AT).append(IrisLightCoords.RELIGHT_SUPPORT);
        }
        out.append("""
            // The colour the pack takes its tint from, with the AO in, or the debug paint instead.
            vec3 vs_irisColor(vec3 color, float ao, vec4 paint) {
                return paint.a > 1.5 ? vec3(paint.r, ao, paint.b) : paint.a > 0.5 ? paint.rgb : color * ao;
            }

            void main() {
                float vsAo = 1.0;
                vec4 vsPaint = vec4(0.0);
                bool vsTakesAo = vs_irisTerrainNormal.w > 0.5;
            """);
        if (mode.fragmentLight()) {
            out.append("""
                    vec2 vsGiven = vs_irisLightGiven.xy;
                    float vsWorldAo, vsFromWorld, vsFromShips;
                    vec2 vsLight = vs_irisLightAt(vsGiven, vs_irisTerrainFromOrigin.xyz, vs_irisTerrainNormal.xyz,
                        vsWorldAo, vsFromWorld, vsFromShips);
                    if (vsTakesAo && vsWorldAo >= 0.0) vsAo = vsWorldAo;
                    vsPaint = vs_irisDebugPaint(vsGiven.x, vsFromWorld, vsFromShips);
                    if (vsPaint.a > 0.0) vsLight = vec2(15.0);
                """);
        }
        if (mode.fragmentAo()) {
            out.append("""
                    if (vsTakesAo && u_VsShipOccluderCount > 0) {
                        vsAo = max(0.4, vsAo - (1.0 - vsao_shipAo(vs_irisTerrainFromOrigin.xyz + vec3(u_VsRenderOrigin),
                            vs_irisTerrainNormal.xyz, u_VsSelfShipIndex)));
                    }
                """);
        }
        return out.append(setup.toString().indent(4)).append("    ").append(FRAGMENT_MARKER).append("();\n}\n").toString();
    }

    /** A terrain program's stages as Iris hands them to Sodium; absent stages are null. */
    public record Program(String vertex, String tessControl, String tessEval, String geometry, String fragment) {
    }

    /** How many cuts {@link #cut} takes. One portal makes one. Clip distances use up varyings, so no more than needed. */
    public static final int MAX_CUTS = 4;
    private static final String CUT_MARKER = "vs_irisUncutMain";

    /**
     * A vertex shader that cuts a ship going through a portal where its piece ends (IrisTerrainLightingState.bind sets the
     * uniforms). By clip distances, so that no fragment shader needs to know, the pack's shadow program included. They
     * only cut while GL_CLIP_DISTANCEi is on. For a program with nothing between its vertex and fragment stages, which
     * would have to pass them on.
     *
     * @return null for a source this cannot be added to
     */
    public static String cut(final String source) {
        if (!canPatchVertex(source)) return null;
        final String code = stripComments(source);
        if (code.contains("gl_ClipDistance") || code.contains("gl_PerVertex") || code.contains(CUT_MARKER)
            || !code.contains("_get_draw_translation") || !code.contains("u_RegionOffset")) return null;
        final Matcher main = MAIN.matcher(code);
        if (!main.find()) return null;
        final int open = code.indexOf('{', main.start());
        return code.substring(0, main.start()) + "void " + CUT_MARKER + "() " + code.substring(open) + """

            """ + (code.contains("mat4 u_VsLocalToWorld;") ? "" : "uniform mat4 u_VsLocalToWorld;\n") + """
            uniform int u_VsCutCount;
            uniform vec4 u_VsCuts[%1$d];
            out float gl_ClipDistance[%1$d];

            void main() {
                %2$s();
                vec3 vsFromOrigin = (u_VsLocalToWorld
                    * vec4(_vert_position + _get_draw_translation(_draw_id) + u_RegionOffset, 1.0)).xyz;
                for (int i = 0; i < %1$d; i++) {
                    gl_ClipDistance[i] = i < u_VsCutCount ? dot(u_VsCuts[i].xyz, vsFromOrigin) + u_VsCuts[i].w : 1.0;
                }
            }
            """.formatted(MAX_CUTS, CUT_MARKER);
    }

    /**
     * {@link #cut} for a program that has stages between, whose clip distances would end at the vertex shader: drops the
     * fragments instead, by the position the per-fragment lighting brings along through every stage.
     *
     * @return null for a source without it
     */
    static String cutFragments(final String source) {
        final Matcher main = MAIN.matcher(source);
        if (!source.contains("in vec4 vs_irisTerrainFromOrigin;") || source.contains(CUT_MARKER)
            || !main.find()) return null;
        return source.substring(0, main.start()) + "void " + CUT_MARKER + "() "
            + source.substring(source.indexOf('{', main.start())) + """

            uniform int u_VsDropCount;
            uniform vec4 u_VsCuts[%1$d];

            void main() {
                for (int i = 0; i < u_VsDropCount; i++) {
                    if (dot(u_VsCuts[i].xyz, vs_irisTerrainFromOrigin.xyz) + u_VsCuts[i].w < 0.0) discard;
                }
                %2$s();
            }
            """.formatted(MAX_CUTS, CUT_MARKER);
    }

    private static Program withCuts(final Program program) {
        if (program.tessControl() != null || program.tessEval() != null || program.geometry() != null) {
            final String fragment = cutFragments(program.fragment());
            return fragment == null ? null : new Program(program.vertex(), program.tessControl(), program.tessEval(),
                program.geometry(), fragment);
        }
        final String vertex = cut(program.vertex());
        return vertex == null ? null
            : new Program(vertex, null, null, null, program.fragment());
    }

    /**
     * The program with {@link #cut} in, or as it is with a note why not. Unlike the AO the driver is always asked: going
     * without only means a ship half through a portal is drawn whole at both ends.
     */
    public static Patched patchCuts(final Program program, final Function<Program, String> linkFailure) {
        if (program.vertex() == null || program.fragment() == null) return new Patched(program, null);
        final Program cut = withCuts(program);
        final String failure = cut == null ? "there is no place for it in its shaders" : linkFailure.apply(cut);
        return failure == null ? new Patched(cut, null) : new Patched(program,
            "a ship going through a portal is drawn whole at both ends, as this cannot be made to cut it: " + failure);
    }

    /** What was done to a program, for the log: null when nothing to report. */
    public record Patched(Program program, String note) {
    }

    /** What {@link #plan} found out about a terrain program: enough to patch it in any {@link Mode}. */
    public static final class Plan {
        private final Program program;
        private final boolean flood, dither, ao, light;
        private final List<Carrier> colors;
        private final List<LightCarrier> lights;
        private final List<String> notes = new ArrayList<>();

        private Plan(final Program program, final boolean flood, final boolean dither, final IrisLightCoords.Runner runner) {
            this.program = program;
            this.flood = flood;
            this.dither = dither;
            colors = colorCarriers(program.vertex());
            if (colors.isEmpty()) notes.add("its vertex shader passes the vertex colour to no output, so ship AO cannot reach it");
            if (program.fragment() == null) {
                lights = List.of();
            } else {
                final IrisLightCoords.Found found = IrisLightCoords.find(program.vertex(), runner);
                lights = found.carriers();
                if (lights.isEmpty()) notes.add("ships light and shade it per vertex: " + found.problem());
            }
            ao = !colors.isEmpty() && program.fragment() != null;
            light = !lights.isEmpty();
        }

        /**
         * The program to try first, all of it per fragment and with {@link #cut} in, for a head start on building it; null when
         * there is none. {@link #patch} asks about the same object.
         */
        public Program best() {
            return withCuts(new Mode(ao, light, flood, dither));
        }

        /** The one to try after it, without the AO's varyings: a head start for a program that is likely not to have the room. */
        public Program second() {
            return withCuts(new Mode(false, light, flood, dither));
        }

        private final Map<Mode, Program> cut = new HashMap<>();

        private Program withCuts(final Mode mode) {
            if (!mode.perFragment()) return null;
            return cut.computeIfAbsent(mode, m -> {
                try {
                    return IrisTerrainLightingShader.withCuts(patched(m));
                } catch (final IllegalStateException e) {
                    // For patch to run into, and say.
                    return null;
                }
            });
        }

        private Program patched(final Mode mode) {
            return IrisTerrainLightingShader.patch(program, mode, colors, lights);
        }

        /**
         * The best program that links, and a note of what it lacks. The varyings take some seventeen slots, twelve of them
         * the AO's, and a pack that needs most of the slots itself leaves too few; the driver then refuses the program
         * and the game goes down with it. Such a program has its AO worked out at the vertices, or if that is still too much its
         * light as well. A light coordinate that cannot be found means the same for the light, a vertex colour that goes
         * nowhere that the AO cannot be seen.
         *
         * @param linkFailure why a program does not link, or null when it does (IrisProgramLink.failure). It takes the driver
         *                    seconds, so what is most likely to do is asked first and by itself.
         */
        public Patched patch(final Function<Program, String> linkFailure) {
            final List<String> notes = new ArrayList<>(this.notes);
            final Set<Mode> modes = new LinkedHashSet<>();
            modes.add(new Mode(ao, light, flood, dither));
            modes.add(new Mode(false, light, flood, dither));
            modes.add(new Mode(ao, false, flood, dither));
            // Without the cuts only when nothing goes with them: they take one slot, and the driver seconds more to say so.
            for (final boolean cuts : new boolean[] {true, false}) {
                for (final Mode mode : modes) {
                    if (!mode.perFragment()) continue;
                    Program tried = cuts ? withCuts(mode) : null;
                    if (tried == null) {
                        try {
                            tried = patched(mode);
                        } catch (final IllegalStateException e) {
                            // The AO alone has always had a way through.
                            if (!mode.fragmentLight()) throw e;
                            if (cuts) notes.add(e.getMessage());
                            continue;
                        }
                        if (cuts) continue;
                    }
                    final String failure = linkFailure.apply(tried);
                    if (failure == null) return cuts ? done(tried, notes) : patchCuts(done(tried, notes), linkFailure);
                    notes.add("the driver cannot link it with ships' " + (!mode.fragmentAo() ? "light" : !mode.fragmentLight() ? "AO"
                        : "AO and light") + " per fragment" + (cuts ? "" : " and nothing else") + ": " + failure);
                }
            }
            if (ao || light) notes.add("so all of it is per vertex");
            return patchCuts(done(new Program(vertex(program.vertex(), new Mode(false, false, flood, dither), ""),
                program.tessControl(), program.tessEval(), program.geometry(), program.fragment()), notes), linkFailure);
        }

        private static Patched done(final Program program, final List<String> notes) {
            return new Patched(program, notes.isEmpty() ? null : String.join("; ", notes));
        }

        private static Patched patchCuts(final Patched patched, final Function<Program, String> linkFailure) {
            final Patched cut = IrisTerrainLightingShader.patchCuts(patched.program(), linkFailure);
            return new Patched(cut.program(), patched.note() == null ? cut.note() : cut.note() == null ? patched.note()
                : patched.note() + "; " + cut.note());
        }
    }

    /**
     * Gets ready to patch every stage of one terrain program together: the vertex patch, its varyings relayed through any
     * tessellation and geometry stages (see {@link #relay}), the fragment patch, which applies the light and the AO to what the
     * last of them hands over, and the {@link #cut}.
     *
     * @param flood  whether there are compute shaders, see lightDefines
     * @param dither see {@link #dithersLod}
     * @param runner runs a vertex shader (IrisProgramLink.run)
     * @return null for a program without anything to patch, which is not Iris's Sodium transform's
     */
    public static Plan plan(final Program program, final boolean flood, final boolean dither,
        final IrisLightCoords.Runner runner) {
        return program.vertex() == null || !canPatchVertex(program.vertex()) ? null : new Plan(program, flood, dither, runner);
    }

    private static Program patch(final Program program, final Mode mode, final List<Carrier> fromVertex,
        final List<LightCarrier> lightFromVertex) {
        final String[] stages = {program.tessControl(), program.tessEval(), program.geometry()};
        final Stage[] kinds = {Stage.TESS_CONTROL, Stage.TESS_EVAL, Stage.GEOMETRY};
        int last = -1;
        for (int i = 0; i < stages.length; i++) {
            if (stages[i] != null) last = i;
        }
        String suffix = last < 0 ? "" : "_vs0";
        final String vertex = vertex(program.vertex(), mode, suffix);
        List<Carrier> colors = fromVertex;
        List<LightCarrier> lights = mode.fragmentLight() ? lightFromVertex : List.of();
        int step = 1;
        for (int i = 0; i < stages.length; i++) {
            if (stages[i] == null) continue;
            final String out = i == last ? "" : "_vs" + step++;
            final Relay relay = relay(stages[i], kinds[i], mode, colors, lights, suffix, out);
            stages[i] = relay.source();
            colors = relay.colors();
            lights = relay.lights();
            suffix = out;
        }
        return new Program(vertex, stages[0], stages[1], stages[2], fragment(program.fragment(), mode, colors, lights));
    }

    /** A varying the vertex patch writes and the fragment patch reads; {@code count} 0 for a non-array. */
    private record Varying(String name, String type, boolean flat, int count) {
    }

    private static final List<Varying> POINT_VARYINGS = List.of(
        new Varying("vs_irisTerrainFromOrigin", "vec4", false, 0),
        new Varying("vs_irisTerrainNormal", "vec4", true, 0)
    );
    private static final List<Varying> AO_VARYINGS = List.of(
        new Varying("v_VsAoManhattan", "vec4", false, 3),
        new Varying("v_VsAoCells", "uvec4", true, 3),
        new Varying("v_VsAoOrigin", "vec4", true, 3),
        new Varying("v_VsAoNormal", "vec4", true, 3)
    );
    private static final Varying GIVEN_VARYING = new Varying("vs_irisLightGiven", "vec4", false, 0);
    private static final Varying SHIPS_VARYING = new Varying("v_VsShadeShips", "uvec4", true, 0);

    private static List<Varying> varyings(final Mode mode) {
        final List<Varying> varyings = new ArrayList<>(POINT_VARYINGS);
        if (mode.fragmentAo()) varyings.addAll(AO_VARYINGS);
        if (mode.fragmentLight()) varyings.add(GIVEN_VARYING);
        if (mode.fragmentLight() && mode.flood()) varyings.add(SHIPS_VARYING);
        return varyings;
    }

    private static final String RELAY_MARKER = "vs_irisAoRelay";
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version\\s+(\\d+)[^\\n]*\\n");
    private static final Pattern STATEMENT = Pattern.compile(
        "(?<![\\w.\\]])([A-Za-z_]\\w*)\\s*(?:\\[([^\\]]+)\\])?\\s*(?:\\.\\s*([A-Za-z_]\\w*))?\\s*=(?!=)([^;{}]*);");

    /** The tessellation and geometry stages {@link #relay} handles. */
    public enum Stage { TESS_CONTROL, TESS_EVAL, GEOMETRY }

    /** A stage patched by {@link #relay}, and the carriers it outputs, for the stage after it. */
    public record Relay(String source, List<Carrier> colors, List<LightCarrier> lights) {
    }

    private static String renameVaryings(final String code, final String suffix) {
        if (suffix.isEmpty()) return code;
        String renamed = code;
        for (final Varying varying : varyings(new Mode(true, true, true, false))) {
            renamed = renamed.replaceAll("\\b" + varying.name() + "\\b", varying.name() + suffix);
        }
        return renamed;
    }

    /**
     * Passes the varyings through a tessellation or geometry stage the way the stage passes the pack's own vertex
     * colour, or where it has none its light coordinate: after every statement that writes such a carrier from an input
     * carrier, the same write for each varying, with the same indices. Smooth ones take the pack's own expression (so a tessellation
     * evaluation stage's interpolation weights carry over), flat ones the first input it reads.
     *
     * @param colors    the colour carriers the previous stage outputs
     * @param lights    the light carriers it outputs, if the light is to be per fragment
     * @param inSuffix  the suffix the previous stage gave the varyings
     * @param outSuffix the suffix to give them here; empty for the stage before the fragment shader
     * @throws IllegalStateException when the stage relays none of the carriers, so the AO has no path through it, or the light
     */
    public static Relay relay(final String source, final Stage stage, final Mode mode, final List<Carrier> colors,
        final List<LightCarrier> lights, final String inSuffix, final String outSuffix) {
        String code = stripComments(source);
        final Map<Carrier, Pattern> colorReads = inputReads(code, colors);
        final Map<Carrier, Pattern> lightReads = inputReads(code, lights.stream().map(LightCarrier::carrier).toList());
        // Where the varyings are written along.
        final Map<Carrier, Pattern> guides = colorReads.isEmpty() ? lightReads : colorReads;
        final List<Varying> varyings = varyings(mode);

        final Set<Carrier> outColors = new LinkedHashSet<>();
        final Map<Carrier, LightCarrier> outLights = new LinkedHashMap<>();
        final StringBuilder patched = new StringBuilder();
        final Matcher statement = STATEMENT.matcher(code);
        int copied = 0;
        while (statement.find()) {
            final String rhs = statement.group(4);
            final Carrier color = firstRead(colorReads, rhs), light = firstRead(lightReads, rhs), guide = firstRead(guides, rhs);
            if (color == null && light == null) continue;
            final Carrier carrier = outputCarrier(code, statement.group(1), statement.group(3));
            if (carrier == null) continue;
            if (color != null) outColors.add(carrier);
            for (final LightCarrier in : lights) {
                if (!in.carrier().equals(light)) continue;
                if (!carrier.type().equals(in.carrier().type())) {
                    throw new IllegalStateException("Shader pack terrain " + stage + " shader passes the light coordinate on "
                        + "as another type, " + carrier.type() + " " + carrier.name());
                }
                outLights.put(carrier, in.as(carrier));
            }
            if (guide == null) continue;

            final Pattern access = guides.get(guide);
            final Matcher first = access.matcher(rhs);
            first.find();
            final String firstIndex = first.group(1);
            final String lhsIndex = statement.group(2);
            final StringBuilder writes = new StringBuilder();
            for (final Varying varying : varyings) {
                for (int k = 0; k < Math.max(varying.count(), 1); k++) {
                    final String element = varying.count() > 0 ? "[" + k + "]" : "";
                    final String source0 = varying.name() + inSuffix;
                    final String value = varying.flat()
                        ? source0 + "[" + firstIndex + "]" + element
                        : access.matcher(rhs).replaceAll(
                            Matcher.quoteReplacement(source0) + "[$1]" + Matcher.quoteReplacement(element));
                    writes.append(' ').append(varying.name()).append(outSuffix)
                        .append(lhsIndex != null ? "[" + lhsIndex + "]" : "").append(element)
                        .append(" = ").append(value.trim()).append(';');
                }
            }
            patched.append(code, copied, statement.end()).append(writes);
            copied = statement.end();
        }
        if (copied == 0 || mode.fragmentAo() && outColors.isEmpty()) {
            throw new IllegalStateException("Shader pack terrain " + stage + " shader relays none of the outputs that "
                + "carry the vertex colour, so the ship AO varyings have no path through it");
        }
        if (!lights.isEmpty() && outLights.isEmpty()) {
            throw new IllegalStateException("Shader pack terrain " + stage + " shader relays none of the outputs that "
                + "carry the light coordinate, so ships' light has no path through it");
        }
        patched.append(code.substring(copied));
        code = patched.toString();

        final StringBuilder declarations = new StringBuilder("const int " + RELAY_MARKER + " = 1;\n");
        for (final Varying varying : varyings) {
            final String array = varying.count() > 0 ? "[" + varying.count() + "]" : "";
            // Interpolation qualifiers have to match across every stage boundary, not only into the fragment shader.
            final String flat = varying.flat() ? "flat " : "";
            declarations.append(flat).append("in ").append(varying.type()).append(' ').append(varying.name()).append(inSuffix)
                .append("[]").append(array).append(";\n");
            declarations.append(flat).append("out ").append(varying.type())
                .append(' ').append(varying.name()).append(outSuffix)
                .append(stage == Stage.TESS_CONTROL ? "[]" : "").append(array).append(";\n");
        }
        final Matcher main = MAIN.matcher(code);
        if (!main.find()) throw new IllegalArgumentException("Iris terrain " + stage + " shader has no main function");
        code = code.substring(0, main.start()) + declarations + code.substring(main.start());

        // Per-vertex arrays of the array varyings are arrays of arrays, core from GLSL 4.30.
        final Matcher version = VERSION.matcher(code);
        if (version.find() && Integer.parseInt(version.group(1)) < 430) {
            code = code.substring(0, version.end()) + "#extension GL_ARB_arrays_of_arrays : require\n"
                + code.substring(version.end());
        }
        return new Relay(code, new ArrayList<>(outColors), new ArrayList<>(outLights.values()));
    }

    /** How a stage with an input per vertex reads each carrier it has: inst[idx].member for a block, name[idx] for a plain varying. */
    private static Map<Carrier, Pattern> inputReads(final String code, final List<Carrier> carriers) {
        final Map<Carrier, Pattern> reads = new LinkedHashMap<>();
        for (final Carrier carrier : carriers) {
            if (carrier.block() == null) {
                reads.put(carrier, Pattern.compile("(?<![\\w.])" + Pattern.quote(carrier.name()) + "\\s*\\[([^\\]]+)\\]"));
                continue;
            }
            final Matcher block = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "in\\s+"
                + Pattern.quote(carrier.block()) + "\\s*\\{[^}]*\\}\\s*([A-Za-z_]\\w*)\\s*\\[[^\\]]*\\]\\s*;").matcher(code);
            if (!block.find()) continue;
            reads.put(carrier, Pattern.compile("(?<![\\w.])" + Pattern.quote(block.group(1))
                + "\\s*\\[([^\\]]+)\\]\\s*\\.\\s*" + Pattern.quote(carrier.name()) + "\\b"));
        }
        return reads;
    }

    private static Carrier firstRead(final Map<Carrier, Pattern> reads, final String expression) {
        for (final Map.Entry<Carrier, Pattern> read : reads.entrySet()) {
            if (read.getValue().matcher(expression).find()) return read.getKey();
        }
        return null;
    }

    /** The output carrier a statement writes: a member of a named or anonymous output block, or a plain output. */
    private static Carrier outputCarrier(final String code, final String name, final String member) {
        if (member != null) {
            final Matcher block = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+([A-Za-z_]\\w*)\\s*\\{([^}]*)\\}\\s*"
                + Pattern.quote(name) + "\\s*(?:\\[[^\\]]*\\])?\\s*;").matcher(code);
            if (!block.find()) return null;
            final String type = memberType(block.group(2), member);
            return type == null ? null : new Carrier(block.group(1), member, type);
        }
        final Matcher plain = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+(float|vec[234])\\s+" + Pattern.quote(name)
            + "\\s*(?:\\[[^\\]]*\\])?\\s*;").matcher(code);
        if (plain.find()) return new Carrier(null, name, plain.group(1));
        final Matcher anonymous = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+([A-Za-z_]\\w*)\\s*\\{([^}]*)\\}\\s*;")
            .matcher(code);
        while (anonymous.find()) {
            final String type = memberType(anonymous.group(2), name);
            if (type != null) return new Carrier(anonymous.group(1), name, type);
        }
        return null;
    }

    private static String memberType(final String body, final String member) {
        final Matcher m = BLOCK_MEMBER.matcher(body);
        while (m.find()) {
            if (m.group(2).equals(member) && m.group(1).startsWith("vec")) return m.group(1);
        }
        return null;
    }

    private static final Pattern GLOBAL_INITIALIZER = Pattern.compile(
        "(?s)^(\\s*(?:(?:highp|mediump|lowp|precise)\\s+)*[A-Za-z_]\\w*(?:\\s*\\[\\s*\\w*\\s*\\])?\\s+([A-Za-z_]\\w*)"
            + "(?:\\s*\\[\\s*\\w*\\s*\\])?)\\s*=(?!=)(.*)$");

    /**
     * Strips the initialiser off every file-scope variable whose initialiser reads one of {@code names}, or one of
     * the variables stripped before it, and appends the assignment to {@code late} instead, in the pack's order.
     */
    private static String deferGlobalInitializers(final String code, final Set<String> names, final StringBuilder late) {
        final StringBuilder out = new StringBuilder();
        int depth = 0;
        int statementStart = 0;
        for (int i = 0; i < code.length(); i++) {
            final char c = code.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) {
                    out.append(code, statementStart, i + 1);
                    statementStart = i + 1;
                }
            } else if (c == ';' && depth == 0) {
                final String statement = code.substring(statementStart, i);
                final Matcher m = GLOBAL_INITIALIZER.matcher(statement);
                final String head = statement.stripLeading();
                if (m.matches() && !head.startsWith("const") && !head.startsWith("uniform") && !head.startsWith("in ")
                    && !head.startsWith("out ") && !head.startsWith("layout") && !head.startsWith("#")
                    && mentionsAny(m.group(3), names)) {
                    out.append(m.group(1)).append(';');
                    late.append(m.group(2)).append(" = ").append(m.group(3).trim()).append(";\n");
                    names.add(m.group(2));
                } else {
                    out.append(statement).append(';');
                }
                statementStart = i + 1;
            }
        }
        return out.append(code.substring(statementStart)).toString();
    }

    /** An assignment target as the taint set names it: swizzles dropped, members kept as "instance.member". */
    private static String target(final String lhs) {
        final String[] parts = lhs.replaceAll("\\s+", "").split("\\.");
        int keep = parts.length;
        while (keep > 1 && SWIZZLE.matcher(parts[keep - 1]).matches()) keep--;
        return String.join(".", java.util.Arrays.copyOf(parts, keep));
    }

    private static boolean mentionsAny(final String expression, final Set<String> names) {
        for (final String name : names) {
            final String pattern = name.contains(".")
                ? "\\b" + Pattern.quote(name.substring(0, name.indexOf('.'))) + "\\s*\\.\\s*"
                    + Pattern.quote(name.substring(name.indexOf('.') + 1)) + "\\b"
                : "\\b" + Pattern.quote(name) + "\\b";
            if (Pattern.compile(pattern).matcher(expression).find()) return true;
        }
        return false;
    }

    /** Index of the brace closing the block that opens at {@code open}. */
    private static int closingBrace(final String code, final int open) {
        int depth = 0;
        for (int i = open; i < code.length(); i++) {
            final char c = code.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        throw new IllegalArgumentException("Unbalanced braces in Iris terrain vertex shader");
    }

    static String stripComments(final String source) {
        return COMMENTS.matcher(source).replaceAll(" ");
    }
}
