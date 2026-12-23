package org.valkyrienskies.mod.compat.sodium.shader;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import org.valkyrienskies.mod.common.VS2ChunkAllocator;
import org.valkyrienskies.mod.common.config.VSGameConfig;

/**
 * Packs the AO multiplier, the face direction, and the biome-resolver slot into
 * the alpha byte of a sodium/embeddium chunk vertex color. The VS ship shader
 * decodes the layout to:
 * <ul>
 *   <li>recover the world-space surface normal (after multiplying by the ship's
 *       transform matrix) without having to fall back to {@code dFdx}/{@code dFdy}
 *       on the camera-relative position;</li>
 *   <li>apply directional shade only when the source quad opted in
 *       ({@link net.minecraft.client.renderer.block.model.BakedQuad#isShade()});</li>
 *   <li>apply a world-space biome tint at fragment time.</li>
 * </ul>
 *
 * <p><b>Only applied for shipyard-chunk blocks.</b> World chunks go through
 * sodium's stock shader, which reads {@code v_Color.a} as an 8-bit AO multiplier
 * and {@code v_Color.rgb} as the BlockColors-baked biome tint.
 *
 * <p>Bit layout in the alpha byte (shipyard blocks only):
 * <pre>
 *   bits 0-2: AO level (0=0.0, 1=0.2, 2=0.4, 3=0.6, 4=0.8, 5=1.0, 6/7 unused).
 *             3 bits is enough because sodium's smooth AO produces exactly the
 *             5 fractions of 0.2 — uniform 5/255 quantize to 3 bits is lossless.
 *   bits 3-5: face slot — 0 DOWN, 1 UP, 2 NORTH, 3 SOUTH, 4 WEST, 5 EAST,
 *             6 UNSHADED (emissive faces / fluids), 7 reserved.
 *   bits 6-7: resolverType (0 none, 1 grass, 2 foliage, 3 water).
 * </pre>
 *
 * <p>For biome-dependent quads the RGB component is also forced to white so
 * the shader can multiply in the world-biome color without compounding with
 * the shipyard-biome BlockColors bake.
 */
public final class VsVertexFlagPacker {
    public static final int FACE_DOWN = 0;
    public static final int FACE_UP = 1;
    public static final int FACE_NORTH = 2;
    public static final int FACE_SOUTH = 3;
    public static final int FACE_WEST = 4;
    public static final int FACE_EAST = 5;
    public static final int FACE_UNSHADED = 6;
    /** Emissive / fullbright quad: skip directional shade and AO, force lightmap to max. */
    public static final int FACE_FULLBRIGHT = 7;

    /** Standard MC BLOCK vertex format puts the packed lightmap UV at int offset 6. */
    private static final int VERTEX_LIGHT_OFFSET = 6;

    /**
     * True if the BakedQuad was tagged emissive in its source model JSON
     * ({@code "emissive": true} or a non-zero {@code BakedQuad.getLightEmission()}).
     * Sodium / embeddium store the {@code LightTexture.FULL_BRIGHT} pack into
     * the per-vertex lightmap slot of the BakedQuad's int-packed vertex array
     * for emissive faces; non-emissive faces leave the slot at 0. We probe
     * vertex 0 — emissive flags are quad-level so all four vertices agree.
     */
    public static boolean isEmissiveQuad(BakedQuad quad) {
        int[] verts = quad.getVertices();
        return verts.length > VERTEX_LIGHT_OFFSET && verts[VERTEX_LIGHT_OFFSET] != 0;
    }

    private VsVertexFlagPacker() {}

    public static boolean isShipyardBlock(BlockPos pos) {
        return VS2ChunkAllocator.INSTANCE.isChunkInShipyardCompanion(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /**
     * Which biome colour the shaders multiply into a tinted quad of this block. None with dynamicShipBiomeTinting off: the
     * shaders do not then, and the quad has to keep the colour it was baked with, or grass on a ship comes out white.
     */
    public static int resolverTypeFor(BlockState state) {
        return VSGameConfig.CLIENT.getDynamicShipBiomeTinting() ? BiomeColorResolvers.forBlock(state.getBlock())
            : BiomeColorResolvers.NONE;
    }

    public static int resolverTypeFor(FluidState state) {
        return VSGameConfig.CLIENT.getDynamicShipBiomeTinting() && state.is(FluidTags.WATER) ? BiomeColorResolvers.WATER
            : BiomeColorResolvers.NONE;
    }

    /**
     * Pack the per-quad face direction into the 3-bit face slot used in the AO
     * byte. {@code face} may be null for unshaded / non-cardinal quads — those
     * collapse to the UNSHADED sentinel so the shader skips directional shade.
     */
    public static int faceSlot(Direction face, boolean isShaded) {
        if (!isShaded || face == null) return FACE_UNSHADED;
        return switch (face) {
            case DOWN -> FACE_DOWN;
            case UP -> FACE_UP;
            case NORTH -> FACE_NORTH;
            case SOUTH -> FACE_SOUTH;
            case WEST -> FACE_WEST;
            case EAST -> FACE_EAST;
        };
    }

    /**
     * The directional brightness sodium's LightPipeline pre-multiplies into
     * {@code QuadLightData.br[i]} before we see it. Mirrors vanilla
     * {@code Level.getShade(direction, isShaded)} for the standard overworld
     * values — matches every dimension that doesn't override getShade.
     */
    public static float standardShade(Direction face, boolean isShaded) {
        if (!isShaded || face == null) return 1.0f;
        return switch (face) {
            case UP -> 1.0f;
            case DOWN -> 0.5f;
            case NORTH, SOUTH -> 0.8f;
            case EAST, WEST -> 0.6f;
        };
    }

    /**
     * Pack one vertex color. {@code ao} must be the raw AO multiplier with
     * sodium's directional shade already divided out.
     */
    /**
     * AO level of a light-emitting block's faces. Vanilla (and Sodium) never give those AO -- glowstone renders flat,
     * shaded by face only -- so the VS shaders must not either: the VSH decodes this as AO 1.0 and hands the FSH
     * "shaded, receives no AO", which skips ship AO and world AO.
     */
    public static final int AO_LEVEL_NO_AO = 7;

    /** Whether a block's faces take no AO, as vanilla decides it: light-emitting blocks don't. */
    public static boolean receivesNoAo(final BlockState state) {
        return state.getLightEmission() > 0;
    }

    /**
     * AO level of a face whose AO is multiplied into its colour, as vanilla does it, rather than packed here: the VSH
     * decodes it as AO 1.0 and hands the FSH "shaded by its face, takes no projected AO". Projected AO (world AO and
     * ship AO, worked out at the fragment) assumes a face on the boundary of its block, so only a full cube's faces
     * take it; every other face, and an unshaded quad, keeps the AO Sodium gave it. The face slot still says which way
     * the face points, so the shaders shade it like any other face.
     *
     * <p>Such faces used to be packed as {@link #FACE_UNSHADED} instead, which threw the face direction away: the
     * shaders gave them no shade at all, the ship shader dropped their AO too where it lights from the world, and what
     * was left of Sodium's shade went through the fifths of the AO field (0.48 came out as 0.4). A Create pipe on a
     * ship was flat-shaded whatever the shading settings.
     */
    public static final int AO_LEVEL_IN_COLOR = 6;

    /** Whether a block's faces take projected AO; see {@link #AO_LEVEL_IN_COLOR}. */
    public static boolean receivesProjectedAo(final BlockState state, final net.minecraft.world.level.BlockGetter level,
        final BlockPos pos) {
        return net.minecraft.world.level.block.Block.isShapeFullBlock(state.getOcclusionShape(level, pos));
    }

    public static int packColor(int origColor, float ao, int resolverType, int faceSlot) {
        return packColor(origColor, ao, resolverType, faceSlot, false);
    }

    public static int packColor(int origColor, float ao, int resolverType, int faceSlot, boolean noAo) {
        return packColor(origColor, ao, resolverType, faceSlot, noAo, false);
    }

    /** {@code aoInColor}: multiply {@code ao} into the colour under {@link #AO_LEVEL_IN_COLOR}. */
    public static int packColor(int origColor, float ao, int resolverType, int faceSlot, boolean noAo,
        boolean aoInColor) {
        // A tinted quad's colour is white for the shader to multiply the biome colour into.
        int rgb = (resolverType > 0) ? 0x00FFFFFF : (origColor & 0x00FFFFFF);
        final int aoLevel;
        if (noAo) {
            aoLevel = AO_LEVEL_NO_AO;
        } else if (aoInColor) {
            rgb = scaleRgb(rgb, Math.max(0f, Math.min(1f, ao)));
            aoLevel = AO_LEVEL_IN_COLOR;
        } else {
            // Map [0, 1] → integer level in [0, 5]. Sodium's distinct AO outputs
            // are {0.2, 0.4, 0.6, 0.8, 1.0}, all of which round-trip exactly at this
            // resolution: round(0.2*5)=1, round(1.0*5)=5, etc.
            aoLevel = Math.max(0, Math.min(5, Math.round(Math.max(0f, Math.min(1f, ao)) * 5f)));
        }
        int packed = (aoLevel & 7) | ((faceSlot & 7) << 3) | ((resolverType & 3) << 6);
        return rgb | (packed << 24);
    }

    private static int scaleRgb(final int rgb, final float f) {
        final int c0 = Math.round((rgb & 0xFF) * f);
        final int c1 = Math.round(((rgb >>> 8) & 0xFF) * f);
        final int c2 = Math.round(((rgb >>> 16) & 0xFF) * f);
        return c0 | (c1 << 8) | (c2 << 16);
    }

    /**
     * True while an Iris/Oculus shader pack draws terrain with its own programs. Set each frame on the render thread
     * and read by the chunk meshers, which then leave the vertex colour in the format the pack expects: Sodium's AO
     * and shade stay baked in, and the VS flags above are not written. Shader packs do their own shading, and they
     * read the colour alpha as alpha, so the VS format would hand them flag bits and colours without shade.
     */
    public static volatile boolean irisOwnsTerrain = false;

    /**
     * A ship vertex colour under {@link #irisOwnsTerrain}: {@code writerColor} is what Sodium wrote (AO, shade and
     * alpha untouched), from white in place of the baked tint when the quad is tinted. The lowest bit of B says
     * whether it is tinted, and the lowest bits of R and G hold the resolver type, so the patched pack shader
     * (IrisTerrainLightingShader) multiplies in the biome colour at the ship's world position. 1/255 of colour.
     */
    public static int packIrisColor(final int writerColor, final int resolverType) {
        return packIrisColor(writerColor, resolverType, false);
    }

    /**
     * {@link #packIrisColor(int, int)}, also marking a light-emitting block, which takes no AO: B LSB clear, R LSB
     * set (a tinted quad has B set, so the two never collide).
     */
    public static int packIrisColor(final int writerColor, final int resolverType, final boolean noAo) {
        final int bits = resolverType > 0 ? (0x10000 | (resolverType & 1) | ((resolverType & 2) << 7))
            : noAo ? 0x1 : 0;
        return (writerColor & ~0x00010101) | bits;
    }
}
