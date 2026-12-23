package org.valkyrienskies.mod.compat.iris;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.sodium.shader.VsShaderSource;

/**
 * Patches a shader pack's Sodium terrain programs (as Iris/Oculus hands them to Sodium) so ships and the terrain
 * around them get the VS lighting features that the VS chunk programs give everything when no pack is active.
 *
 * <p>Nothing here depends on how a pack names its variables. Iris's Sodium transform gives every terrain vertex
 * shader a {@code _vert_init()} that decodes the vertex, and every pack reads its lightmap coordinate, colour and
 * position through what it sets. So the vertex patch wraps {@code _vert_init()}:
 * <ul>
 *   <li>the light coordinate becomes the VS one: world light at a ship's real position, plus ship emitter light
 *       on ships and terrain alike. The pack then lights from it in its own style;</li>
 *   <li>a ship quad that takes a biome tint gets the tint of its world position multiplied into its colour (the
 *       mesher marks those vertices, see VsVertexFlagPacker.packIrisColor);</li>
 *   <li>it runs the "Ship AO, vertex half" of the VS chunk VSH (from Iris's {@code iris_Normal}) and passes the
 *       world position and normal on for the fragment half.</li>
 * </ul>
 *
 * <p>Ship AO is the VS chunk shaders' own, split the same way: most of it per vertex, the rest per fragment from
 * the interpolated slots. What it multiplies is found by following the vertex colour. A pack's colour outputs
 * are its own format (Eclipse packs two values into each channel of target 0; scaling that scrambled the decoded
 * albedo into stripes), but every pack multiplies its albedo by the vertex colour, since that is how grass gets
 * its tint. So {@link #colorCarriers} traces {@code _vert_color} through the pack's vertex shader to the outputs
 * that carry it, and the fragment patch hands the pack's own code those inputs with the AO already multiplied
 * in: the AO ends up wherever the pack takes its tint, in whatever form it stores it. Every ship counts except
 * the one being drawn, whose own AO Sodium baked into its vertices.
 *
 * <p>A geometry or tessellation stage would not pass the AO varyings on, so programs with one take the AO per
 * vertex instead, multiplied straight into {@code _vert_color} (see the {@code perFragmentAo} flag of
 * {@link #vertex}).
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
    private static final String EMITTER_SUPPORT = VsShaderSource.load("include/iris_terrain_lighting.glsl");
    private static final String BIOME_SUPPORT = VsShaderSource.load("include/iris_terrain_biome.glsl");
    private static final String FLOOD_SUPPORT = VsShaderSource.load("include/iris_terrain_flood.glsl");
    private static final String WORLD_LIGHT_SUPPORT = VsShaderSource.load("include/iris_terrain_world_light.glsl");
    // Ship AO, both stages, as the VS chunk shaders import it.
    private static final String SHIP_AO =
        VsShaderSource.load("include/vs_ship_ao.glsl");

    /**
     * Carries the include's one scalar varying in the world position's spare component. A pack's own varyings can leave
     * so few slots that the linker has to put a scalar of ours and one of the pack's into the same one, which fails when
     * one is flat and the other smooth (Bliss's gbuffers_water, with its HELD_ITEM_BRIGHTNESS).
     */
    private static final String PACKED_VERTEX_AO = "#define v_VsAoVertex vs_irisTerrainWorldFromCamera.w\n";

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
     * A vertex output the pack's vertex colour reaches: a plain varying ({@code block} null) or a member of an
     * output interface block.
     */
    public record ColorCarrier(String block, String name, String type) {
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
     * @param perFragmentAo run the AO vertex half and pass its varyings on to {@link #fragment}; otherwise
     *                      multiply per-vertex AO into {@code _vert_color}, for programs whose fragment shader the
     *                      varyings cannot reach
     */
    public static String vertex(final String source, final boolean perFragmentAo) {
        return vertex(source, perFragmentAo, "", false);
    }

    /**
     * @param varyingSuffix appended to the AO varyings' names, for a program whose next stage is a tessellation or
     *                      geometry stage that {@link #relay}s them on under their plain names
     */
    public static String vertex(final String source, final boolean perFragmentAo, final String varyingSuffix,
        final boolean dither) {
        if (isPatchedVertex(source)) return source;
        String code = NORMAL_INPUT.matcher(stripComments(source)).replaceAll(" ");
        final Matcher init = VERT_INIT.matcher(code);
        if (!init.find()) throw new IllegalArgumentException("Iris terrain vertex shader has no _vert_init()");
        code = code.substring(0, init.start()) + "void " + VERTEX_MARKER + "() {" + code.substring(init.end());
        // Right after the original, so before anything that calls it, however many times main has been wrapped
        // (the fluid occlusion patch wraps it too). Iris defines the helpers it uses below it, hence the prototypes.
        final int insertAt = closingBrace(code, code.indexOf('{', init.start())) + 1;
        return code.substring(0, insertAt) + renameAoVaryings("""

            in vec3 iris_Normal;

            vec4 getVertexPosition();
            vec3 _get_draw_translation(uint pos);
            uniform vec3 u_VsCameraPosition;
            uniform int u_VsRenderingShip;
            uniform int u_VsDynamicShipLighting;
            uniform int u_VsDynamicShipBiome;
            uniform mat4 u_VsLocalToWorld;
            uniform ivec3 u_VsRenderOrigin;
            uniform int u_VsSelfShipIndex;
            uniform int u_VsDebugPaint;
            """
            + (perFragmentAo ? """
                const int %s = 1;
                out vec4 vs_irisTerrainWorldFromCamera;
                flat out vec3 vs_irisTerrainNormal;
                out vec4 vs_irisDebugPaint;
                """.formatted(PER_FRAGMENT_MARKER) + aoDefines(dither) + PACKED_VERTEX_AO + "#define VS_AO_VERTEX\n" + SHIP_AO
                : aoDefines(dither) + "#define VS_AO_VERTEX\n#define VS_AO_NO_VARYINGS\n" + SHIP_AO)
            + "\n" + BIOME_SUPPORT + "\n" + WORLD_LIGHT_SUPPORT + "\n" + EMITTER_SUPPORT + "\n" + FLOOD_SUPPORT + "\n"
            + """
            %s
            void _vert_init() {
                %s();
                // Camera-relative first: the ship matrix maps to (world - render origin), and the origin is the
                // camera's block, so this stays small and exact however far out the camera is.
                vec3 vsWorldFromCamera = u_VsRenderingShip != 0
                    ? (u_VsLocalToWorld * vec4(_vert_position + _get_draw_translation(_draw_id) + u_RegionOffset, 1.0)).xyz
                        + (vec3(u_VsRenderOrigin) - u_VsCameraPosition)
                    : getVertexPosition().xyz;
                vec3 vsWorldPos = vsWorldFromCamera + u_VsCameraPosition;
                vec3 vsWorldNormal = u_VsRenderingShip != 0 ? mat3(u_VsLocalToWorld) * iris_Normal : iris_Normal;
                vsWorldNormal = dot(vsWorldNormal, vsWorldNormal) > 1e-8 ? normalize(vsWorldNormal) : vec3(0.0, 1.0, 0.0);
                // A light-emitting block, which vanilla never gives AO: the mesher marks it R LSB set, B LSB clear
                // (VsVertexFlagPacker.packIrisColor).
                uvec3 vsMarker = uvec3(_vert_color.rgb * 255.0 + 0.5) & 1u;
                bool vsNoAo = vsMarker.r != 0u && vsMarker.b == 0u;
                %s

                // Light coordinates are level * 16 + 8, and are kept fractional: ship vertices sit on block
                // corners and emitters on block centres, so a rounded level sits exactly on its rounding edge and
                // flips with float noise in the ship's transform. A ship's own blocks keep their baked block light
                // (its torches) and take the world's sky light, as in the VS ship FSH; emitters reach everything.
                ivec2 vsLight = _vert_tex_light_coord;
                // World block (.x) and sky (.y) light a ship's hull keeps from here, in levels (the flood's deficit
                // planes): vanilla's light engine cannot see ships. Sampled half a block out of the face, as vanilla's
                // smooth lighting does, so only cells in front of the surface count. A ship's face is seldom on the
                // block grid, and has its own rule for that, the VS ship FSH's.
                vec2 vsDeficit = u_VsFloodGridValid <= 0 ? vec2(0.0)
                    : u_VsRenderingShip != 0 ? vsf_deficitShip(vsWorldPos, vsWorldNormal)
                    : vs_irisFloodDeficitTrilinear(vs_irisLightPoint(vsWorldPos, vsWorldNormal));
                float vsWorldBlock = 0.0;
                if (u_VsRenderingShip != 0 && u_VsDynamicShipLighting != 0) {
                    vec2 vsWorldLight;
                    if (vs_irisWorldLightSmooth(vsWorldPos, vsWorldNormal, vsWorldLight)) {
                        vsWorldLight = max(vsWorldLight - vsDeficit, vec2(0.0));
                        vsWorldBlock = vsWorldLight.x;
                        ivec2 vsWorldCoord = ivec2(vsWorldLight * 16.0 + 8.0);
                        vsLight = ivec2(max(vsLight.x, vsWorldCoord.x), vsWorldCoord.y);
                    }
                } else if (u_VsRenderingShip == 0) {
                    vsLight = max(vsLight - ivec2(vsDeficit * 16.0 + 0.5), ivec2(8));
                }
                // Ship light, as the VS chunk shaders take it: straight out of the flood, which stops at hulls
                // and terrain (half a block out of a ship's face, as the ship FSH samples it); the unoccluded
                // emitter falloff only where there is no compute flood at all.
                float vsFlood = vsf_floodTrilinear(vsWorldPos + (u_VsRenderingShip != 0 ? vsWorldNormal * 0.5 : vec3(0.0)));
                float vsShipLight = u_VsFloodGridValid != 0 ? max(vsFlood, 0.0)
                    : u_VsFloodGridValid < 0 ? vs_irisTerrainShipLight(vsWorldPos) : 0.0;
                if (vsShipLight > 0.0) {
                    vsLight.x = max(vsLight.x, int(vsShipLight * 16.0 + 8.0));
                }

                // The VS chunk shaders' light debug paint (debugFloodPaint), as a colour for the pack to show
                // unlit: .a 1 paints .rgb, 2 paints it with this fragment's ship AO as green. Picked as the VS
                // chunk shaders pick it: world terrain paints 1, or 2 for anything above, and only with a flood;
                // ships paint from 3, as 4 at exactly 4 and as 3 otherwise.
                float vsBaked = float(_vert_tex_light_coord.x) / 16.0 - 0.5;
                vec4 vsPaint = vec4(0.0);
                bool vsWorldPaint = u_VsRenderingShip == 0 && u_VsFloodGridValid >= 0;
                if (vsWorldPaint && u_VsDebugPaint == 1) {
                    vsPaint = vec4(clamp((vsShipLight - max(vsFlood, 0.0)) / 8.0, 0.0, 1.0),
                        clamp(max(vsFlood, 0.0) / 15.0, 0.0, 1.0), vsFlood < 0.0 && vsShipLight > 0.0 ? 1.0 : 0.0, 1.0);
                } else if (vsWorldPaint && u_VsDebugPaint >= 2) {
                    vsPaint = vec4(clamp(vsBaked / 15.0, 0.0, 1.0), clamp(max(vsFlood, 0.0) / 15.0, 0.0, 1.0), 0.0, 1.0);
                } else if (u_VsRenderingShip != 0 && u_VsDebugPaint >= 3 && u_VsDebugPaint != 4) {
                    vsPaint = vec4(clamp(vsBaked / 15.0, 0.0, 1.0), clamp(vsWorldBlock / 15.0, 0.0, 1.0), 0.2, 1.0);
                } else if (u_VsRenderingShip != 0 && u_VsDebugPaint == 4) {
                    vsPaint = vec4(clamp(vsShipLight / 15.0, 0.0, 1.0), 0.0, 0.2, 2.0);
                }
                if (vsPaint.a > 0.0) vsLight = ivec2(240);
                _vert_tex_light_coord = vsLight;

                if (u_VsRenderingShip != 0 && u_VsDynamicShipBiome != 0) {
                    uvec3 vsBits = uvec3(_vert_color.rgb * 255.0 + 0.5) & 1u;
                    if (vsBits.b != 0u) {
                        int vsResolver = int(vsBits.r | (vsBits.g << 1u));
                        _vert_color.rgb *= vs_irisBiomeColorAt(vsWorldPos, vsResolver - 1);
                    }
                }

                %s
            }
            """.formatted(
                perFragmentAo ? "" : PER_VERTEX_AO,
                VERTEX_MARKER,
                perFragmentAo ? """
                    // The fragment half takes the same normal the vertex half picked its AO candidates with.
                    vs_irisTerrainWorldFromCamera.xyz = vsWorldFromCamera;
                    // A zero normal tells it the face takes no AO.
                    vs_irisTerrainNormal = vsNoAo ? vec3(0.0) : vsWorldNormal;
                    vsao_emit(!vsNoAo, vsWorldPos, vsWorldNormal, u_VsSelfShipIndex);""" : "",
                perFragmentAo ? "vs_irisDebugPaint = vsPaint;" : """
                    // After the biome tint, which reads marker bits out of the colour this changes.
                    float vsAo = u_VsShipOccluderCount > 0 && !vsNoAo
                        ? vs_irisShipAo(vsWorldPos, vsWorldNormal, u_VsSelfShipIndex) : 1.0;
                    _vert_color.rgb = vsPaint.a > 1.5 ? vec3(vsPaint.r, vsAo, vsPaint.b)
                        : vsPaint.a > 0.5 ? vsPaint.rgb : _vert_color.rgb * vsAo;""")
            , varyingSuffix)
            + code.substring(insertAt);
    }

    /**
     * The vec3/vec4 outputs of a vertex shader that the vertex colour reaches: {@code _vert_color} followed through
     * every assignment, locals and swizzles included, to a fixpoint. Flow-insensitive, so it can only err towards
     * more carriers, and a carrier is only ever an output that some of the vertex colour went into.
     */
    public static List<ColorCarrier> colorCarriers(final String vertexSource) {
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

        final List<ColorCarrier> carriers = new ArrayList<>();
        final Matcher plain = PLAIN_OUTPUT.matcher(code);
        while (plain.find()) {
            for (final String declarator : plain.group(2).split(",")) {
                final String name = declarator.trim().replaceAll("\\s*\\[.*", "");
                if (tainted.contains(name)) carriers.add(new ColorCarrier(null, name, plain.group(1)));
            }
        }
        final Matcher block = BLOCK_OUTPUT.matcher(code);
        while (block.find()) {
            final Matcher member = BLOCK_MEMBER.matcher(block.group(2));
            while (member.find()) {
                // An anonymous block's members are written by their bare names.
                final String written = block.group(3) == null ? member.group(2) : block.group(3) + "." + member.group(2);
                if (member.group(1).startsWith("vec") && tainted.contains(written)) {
                    carriers.add(new ColorCarrier(block.group(1), member.group(2), member.group(1)));
                }
            }
        }
        return carriers;
    }

    /**
     * Wraps the pack's fragment {@code main()} so every read of a colour carrier (see {@link #colorCarriers}) sees
     * it multiplied by this fragment's ship AO, computed from the vertex half's varyings before the pack's main
     * runs. Only RGB: alpha is the pack's (cutout, translucency).
     *
     * @throws IllegalStateException when the fragment shader reads none of the carriers: then nothing the AO could
     *                               be applied to reaches it, and silently going without would hide why
     */
    public static String fragment(final String source, final String patchedVertex) {
        return fragment(source, colorCarriers(patchedVertex), patchedVertex.contains("#define VS_AO_LOD_DITHER"));
    }

    /**
     * {@link #fragment(String, String)}, given the carriers the stage before the fragment shader outputs, and whether
     * the vertex patch dithers the LOD transition (the fragment stage has to match it).
     */
    public static String fragment(final String source, final List<ColorCarrier> carriers, final boolean dither) {
        if (source.contains(FRAGMENT_MARKER)) return source;
        String code = stripComments(source);
        final StringBuilder setup = new StringBuilder();
        int index = 0;
        for (final ColorCarrier carrier : carriers) {
            final String global = "vs_irisAoColor" + index;
            final Matcher declaration;
            final String read;
            if (carrier.block() == null) {
                declaration = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "in\\s+" + carrier.type()
                    + "\\s+" + Pattern.quote(carrier.name()) + "\\s*;").matcher(code);
                read = "(?<![\\w.])" + Pattern.quote(carrier.name()) + "\\b";
                if (!declaration.find()) continue;
                code = code.substring(0, declaration.end())
                    + "\n" + carrier.type() + " " + global + ";\n"
                    + code.substring(declaration.end()).replaceAll(read, global);
                setup.append(global).append(" = ").append(carrier.name()).append(";\n");
            } else {
                declaration = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "in\\s+" + Pattern.quote(carrier.block())
                    + "\\s*\\{[^}]*\\}\\s*([A-Za-z_]\\w*)?\\s*;").matcher(code);
                if (!declaration.find()) continue;
                // An anonymous block's members are read by their bare names; a member access is someone else's.
                final String instance = declaration.group(1);
                final String access = instance == null ? carrier.name() : instance + "." + carrier.name();
                read = instance == null
                    ? "(?<![\\w.])" + Pattern.quote(carrier.name()) + "\\b"
                    : "(?<![\\w.])" + Pattern.quote(instance) + "\\s*\\.\\s*" + Pattern.quote(carrier.name()) + "\\b";
                final String after = code.substring(declaration.end());
                if (!Pattern.compile(read).matcher(after).find()) continue;
                code = code.substring(0, declaration.end())
                    + "\n" + carrier.type() + " " + global + ";\n"
                    + after.replaceAll(read, global);
                setup.append(global).append(" = ").append(access).append(";\n");
            }
            setup.append(global).append(".rgb = vs_irisAoColor(").append(global).append(".rgb, vsAo);\n");
            index++;
        }
        if (index == 0) {
            throw new IllegalStateException("Shader pack terrain fragment shader reads none of the outputs its vertex "
                + "shader passes the vertex colour through, so ship AO has nothing to apply to");
        }
        // A global initialised from a carrier (Amethyst: "vec4 glColor = glColorRaw;" at file scope) is evaluated
        // before main, so before the copies above hold anything: its initialisation moves to after them.
        final Set<String> deferred = new LinkedHashSet<>();
        for (int i = 0; i < index; i++) deferred.add("vs_irisAoColor" + i);
        final StringBuilder late = new StringBuilder();
        code = deferGlobalInitializers(code, deferred, late);
        setup.append(late);
        final Matcher main = MAIN.matcher(code);
        if (!main.find()) throw new IllegalArgumentException("Iris terrain fragment shader has no main function");
        return main.replaceFirst("void " + FRAGMENT_MARKER + "() {")
            + """
            in vec4 vs_irisTerrainWorldFromCamera;
            flat in vec3 vs_irisTerrainNormal;
            in vec4 vs_irisDebugPaint;
            uniform vec3 u_VsCameraPosition;
            uniform int u_VsSelfShipIndex;
            """
            + aoDefines(dither)
            + PACKED_VERTEX_AO
            + SHIP_AO
            + """
            // The colour the pack takes its tint from, with ship AO in, or the vertex half's debug paint instead.
            vec3 vs_irisAoColor(vec3 color, float ao) {
                if (vs_irisDebugPaint.a > 1.5) return vec3(vs_irisDebugPaint.r, ao, vs_irisDebugPaint.b);
                if (vs_irisDebugPaint.a > 0.5) return vs_irisDebugPaint.rgb;
                return color * ao;
            }
            """
            + """
            void main() {
                // A zero normal is a light-emitting block, which takes no AO.
                float vsAo = u_VsShipOccluderCount > 0 && dot(vs_irisTerrainNormal, vs_irisTerrainNormal) > 0.5
                    ? vsao_shipAo(vs_irisTerrainWorldFromCamera.xyz + u_VsCameraPosition, vs_irisTerrainNormal,
                        u_VsSelfShipIndex)
                    : 1.0;
            %s    %s();
            }
            """.formatted(setup.toString().indent(4), FRAGMENT_MARKER);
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
     * fragments instead, by the position the per-fragment ship AO brings along through every stage.
     *
     * @return null for a source without it
     */
    static String cutFragments(final String source) {
        final Matcher main = MAIN.matcher(source);
        if (!source.contains("in vec4 vs_irisTerrainWorldFromCamera;") || source.contains(CUT_MARKER)
            || !main.find()) return null;
        return source.substring(0, main.start()) + "void " + CUT_MARKER + "() "
            + source.substring(source.indexOf('{', main.start())) + """

            uniform int u_VsCutCount;
            uniform vec4 u_VsCuts[%1$d];
            uniform vec3 u_VsCameraFromOrigin;

            void main() {
                for (int i = 0; i < u_VsCutCount; i++) {
                    if (dot(u_VsCuts[i].xyz, vs_irisTerrainWorldFromCamera.xyz + u_VsCameraFromOrigin) + u_VsCuts[i].w < 0.0) discard;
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

    /** What {@link #patchProgram} did, for the log: null when nothing to report. */
    public record Patched(Program program, String note) {
    }

    /**
     * Patches every stage of one terrain program together: the vertex patch, ship AO relayed through any
     * tessellation and geometry stages (see {@link #relay}), and the fragment patch applying it to the colour the
     * last of them hands over. A pack whose vertex shader passes the vertex colour nowhere gets the per-vertex AO,
     * which then has no visible effect either, and a note saying so.
     */
    public static Patched patchProgram(final Program program) {
        return patchProgram(program, false, patched -> null);
    }

    /**
     * {@link #patchProgram(Program)}, with ship AO dithering between its distance tiers (see {@link #dithersLod}).
     *
     * @param linkFailure why a program does not link, or null when it does (IrisProgramLink). The AO varyings take some
     *                    sixteen slots, and a pack that needs most of them itself leaves too few; the driver then refuses
     *                    the program and the game goes down with it. Such a program gets the per-vertex AO instead,
     *                    which needs no varyings, and a note saying so.
     */
    public static Patched patchProgram(final Program program, final boolean dither,
        final Function<Program, String> linkFailure) {
        if (program.vertex() == null || !canPatchVertex(program.vertex())) return new Patched(program, null);
        final List<ColorCarrier> fromVertex = colorCarriers(program.vertex());
        if (fromVertex.isEmpty() || program.fragment() == null) {
            return new Patched(perVertex(program, dither),
                "its vertex shader passes the vertex colour to no output, so ship AO cannot reach it");
        }
        final String[] stages = {program.tessControl(), program.tessEval(), program.geometry()};
        final Stage[] kinds = {Stage.TESS_CONTROL, Stage.TESS_EVAL, Stage.GEOMETRY};
        int last = -1;
        for (int i = 0; i < stages.length; i++) {
            if (stages[i] != null) last = i;
        }
        String suffix = last < 0 ? "" : "_vs0";
        final String vertex = vertex(program.vertex(), true, suffix, dither);
        List<ColorCarrier> carriers = fromVertex;
        final String[] relayed = stages.clone();
        int step = 1;
        for (int i = 0; i < stages.length; i++) {
            if (stages[i] == null) continue;
            final String out = i == last ? "" : "_vs" + step++;
            final Relay relay = relay(stages[i], kinds[i], carriers, suffix, out);
            relayed[i] = relay.source();
            carriers = relay.carriers();
            suffix = out;
        }
        final Program perFragment =
            new Program(vertex, relayed[0], relayed[1], relayed[2], fragment(program.fragment(), carriers, dither));
        final String failure = linkFailure.apply(perFragment);
        if (failure == null) return new Patched(perFragment, null);
        return new Patched(perVertex(program, dither),
            "the driver cannot link it with per-fragment ship AO, so it gets ship AO per vertex: " + failure);
    }

    private static Program perVertex(final Program program, final boolean dither) {
        return new Program(vertex(program.vertex(), false, "", dither), program.tessControl(), program.tessEval(),
            program.geometry(), program.fragment());
    }

    /** The AO varyings the vertex half writes and the fragment half reads; {@code count} 0 for a non-array. */
    private record AoVarying(String name, String type, boolean flat, int count) {
    }

    private static final List<AoVarying> AO_VARYINGS = List.of(
        new AoVarying("vs_irisTerrainWorldFromCamera", "vec4", false, 0),
        new AoVarying("vs_irisTerrainNormal", "vec3", true, 0),
        new AoVarying("vs_irisDebugPaint", "vec4", false, 0),
        new AoVarying("v_VsAoManhattan", "vec4", false, 3),
        new AoVarying("v_VsAoCells", "uvec4", true, 3),
        new AoVarying("v_VsAoOrigin", "vec4", true, 3),
        new AoVarying("v_VsAoNormal", "vec4", true, 3)
    );
    private static final String RELAY_MARKER = "vs_irisAoRelay";
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#version\\s+(\\d+)[^\\n]*\\n");
    private static final Pattern STATEMENT = Pattern.compile(
        "(?<![\\w.\\]])([A-Za-z_]\\w*)\\s*(?:\\[([^\\]]+)\\])?\\s*(?:\\.\\s*([A-Za-z_]\\w*))?\\s*=(?!=)([^;{}]*);");

    /** The tessellation and geometry stages {@link #relay} handles. */
    public enum Stage { TESS_CONTROL, TESS_EVAL, GEOMETRY }

    /** A stage patched by {@link #relay}, and the colour carriers it outputs, for the stage after it. */
    public record Relay(String source, List<ColorCarrier> carriers) {
    }

    private static String renameAoVaryings(final String code, final String suffix) {
        if (suffix.isEmpty()) return code;
        String renamed = code;
        for (final AoVarying varying : AO_VARYINGS) {
            renamed = renamed.replaceAll("\\b" + varying.name() + "\\b", varying.name() + suffix);
        }
        return renamed;
    }

    /**
     * Passes the AO varyings through a tessellation or geometry stage the way the stage passes the pack's own
     * vertex colour: after every statement that writes a colour carrier from an input carrier, the same write for
     * each varying, with the same indices. Smooth ones take the pack's own expression (so a tessellation
     * evaluation stage's interpolation weights carry over), flat ones the first input it reads.
     *
     * @param in        the colour carriers the previous stage outputs
     * @param inSuffix  the suffix the previous stage gave the AO varyings
     * @param outSuffix the suffix to give them here; empty for the stage before the fragment shader
     * @throws IllegalStateException when the stage relays none of the carriers, so the AO has no path through it
     */
    public static Relay relay(final String source, final Stage stage, final List<ColorCarrier> in,
        final String inSuffix, final String outSuffix) {
        String code = stripComments(source);
        // Input accesses of each carrier: inst[idx].member for a block, name[idx] for a plain varying.
        final List<Pattern> accesses = new ArrayList<>();
        for (final ColorCarrier carrier : in) {
            if (carrier.block() == null) {
                accesses.add(Pattern.compile("(?<![\\w.])" + Pattern.quote(carrier.name()) + "\\s*\\[([^\\]]+)\\]"));
            } else {
                final Matcher block = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "in\\s+"
                    + Pattern.quote(carrier.block()) + "\\s*\\{[^}]*\\}\\s*([A-Za-z_]\\w*)\\s*\\[[^\\]]*\\]\\s*;")
                    .matcher(code);
                if (!block.find()) continue;
                accesses.add(Pattern.compile("(?<![\\w.])" + Pattern.quote(block.group(1))
                    + "\\s*\\[([^\\]]+)\\]\\s*\\.\\s*" + Pattern.quote(carrier.name()) + "\\b"));
            }
        }

        final Map<String, ColorCarrier> outCarriers = new LinkedHashMap<>();
        final StringBuilder patched = new StringBuilder();
        final Matcher statement = STATEMENT.matcher(code);
        int copied = 0;
        while (statement.find()) {
            final String rhs = statement.group(4);
            Pattern access = null;
            for (final Pattern candidate : accesses) {
                if (candidate.matcher(rhs).find()) {
                    access = candidate;
                    break;
                }
            }
            if (access == null) continue;
            final ColorCarrier carrier = outputCarrier(code, statement.group(1), statement.group(3));
            if (carrier == null) continue;
            outCarriers.put(carrier.block() + "." + carrier.name(), carrier);

            final Matcher first = access.matcher(rhs);
            first.find();
            final String firstIndex = first.group(1);
            final String lhsIndex = statement.group(2);
            final StringBuilder writes = new StringBuilder();
            for (final AoVarying varying : AO_VARYINGS) {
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
        if (outCarriers.isEmpty()) {
            throw new IllegalStateException("Shader pack terrain " + stage + " shader relays none of the outputs that "
                + "carry the vertex colour, so the ship AO varyings have no path through it");
        }
        patched.append(code.substring(copied));
        code = patched.toString();

        final StringBuilder declarations = new StringBuilder("const int " + RELAY_MARKER + " = 1;\n");
        for (final AoVarying varying : AO_VARYINGS) {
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
        return new Relay(code, new ArrayList<>(outCarriers.values()));
    }

    /** The output carrier a statement writes: a member of a named or anonymous output block, or a plain output. */
    private static ColorCarrier outputCarrier(final String code, final String name, final String member) {
        if (member != null) {
            final Matcher block = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+([A-Za-z_]\\w*)\\s*\\{([^}]*)\\}\\s*"
                + Pattern.quote(name) + "\\s*(?:\\[[^\\]]*\\])?\\s*;").matcher(code);
            if (!block.find()) return null;
            final String type = memberType(block.group(2), member);
            return type == null ? null : new ColorCarrier(block.group(1), member, type);
        }
        final Matcher plain = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+(vec[34])\\s+" + Pattern.quote(name)
            + "\\s*(?:\\[[^\\]]*\\])?\\s*;").matcher(code);
        if (plain.find()) return new ColorCarrier(null, name, plain.group(1));
        final Matcher anonymous = Pattern.compile("(?<![\\w.])" + QUALIFIERS + "out\\s+([A-Za-z_]\\w*)\\s*\\{([^}]*)\\}\\s*;")
            .matcher(code);
        while (anonymous.find()) {
            final String type = memberType(anonymous.group(2), name);
            if (type != null) return new ColorCarrier(anonymous.group(1), name, type);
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

    private static String stripComments(final String source) {
        return COMMENTS.matcher(source).replaceAll(" ");
    }
}
