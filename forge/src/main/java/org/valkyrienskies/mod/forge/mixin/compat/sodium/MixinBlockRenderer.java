package org.valkyrienskies.mod.forge.mixin.compat.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.quad.BakedQuadView;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderContext;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.material.Material;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

import org.embeddedt.embeddium.render.chunk.ChunkColorWriter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.sodium.shader.VsVertexFlagPacker;

/**
 * Embeddium-on-Forge flavor of the chunk-vertex flag packer. Embeddium routes
 * the per-vertex color packing through {@code ChunkColorWriter.writeColor(int, float)}
 * (a per-instance interface dispatch) instead of sodium's direct
 * {@code ColorABGR.withAlpha} call. We rely on
 * {@link org.valkyrienskies.mod.forge.mixin.compat.sodium.MixinEmbeddiumShaderModBridge}
 * forcing the LEGACY writer so the alpha byte still carries the AO multiplier
 * — that's what we steal high bits from.
 */
@Mixin(value = BlockRenderer.class, remap = false)
public class MixinBlockRenderer {
    @Unique
    private boolean vs$shouldPack = false;
    @Unique
    private int vs$resolverType = 0;
    /** {@link VsVertexFlagPacker#irisOwnsTerrain} when this quad was captured. */
    @Unique
    private boolean vs$irisMode = false;
    @Unique
    private int vs$faceSlot = VsVertexFlagPacker.FACE_UNSHADED;
    /** A light-emitting block: no AO, as vanilla has it (VsVertexFlagPacker.AO_LEVEL_NO_AO). */
    @Unique
    private boolean vs$noAo = false;
    @Unique
    private float vs$shadeFactor = 1.0f;
    /** {@link VsVertexFlagPacker#blockSideBits} of each of the quad's vertices, by source index. */
    @Unique
    private final int[] vs$blockSideBits = new int[4];

    @Inject(method = "writeGeometry", at = @At("HEAD"))
    private void vs$captureFlags(BlockRenderContext ctx, ChunkModelBuilder builder, Vec3 origin,
                                 Material material, BakedQuadView quad, int[] colors, QuadLightData light,
                                 CallbackInfo ci) {
        boolean anyShipFeature = VSGameConfig.CLIENT.getDynamicShipBiomeTinting()
                || VSGameConfig.CLIENT.getDynamicShipLighting()
                || VSGameConfig.CLIENT.getBetterVanillaShipShading();
        boolean worldFromShip = VSGameConfig.CLIENT.isShipToWorldShaderEnabled();
        if (!anyShipFeature && !worldFromShip) {
            vs$shouldPack = false;
            return;
        }
        boolean inShipyard = VsVertexFlagPacker.isShipyardBlock(ctx.pos());
        vs$irisMode = VsVertexFlagPacker.irisOwnsTerrain;
        vs$noAo = VsVertexFlagPacker.receivesNoAo(ctx.state());
        if (vs$irisMode) {
            // A shader pack draws terrain: blocks only carry marker bits in their colours' lowest bits (see
            // VsVertexFlagPacker.packIrisColor).
            // Every block goes through packIrisColor, so the marker bits are clear unless set: tinted ship quads,
            // and light-emitting blocks, world or ship, which the shader pack patch gives no ship AO. That costs
            // world blocks at most 1/255 per colour channel.
            final boolean tinted = inShipyard && VSGameConfig.CLIENT.getDynamicShipBiomeTinting();
            vs$shouldPack = true;
            vs$resolverType = (tinted && quad.hasColor()) ? VsVertexFlagPacker.resolverTypeFor(ctx.state()) : 0;
            return;
        }
        // Pack for shipyard blocks when any ship feature is on, and for world
        // blocks when ship-to-world lighting is on (the world FSH decodes the
        // face slot to get an exact world normal for AO sampling).
        vs$shouldPack = (inShipyard && anyShipFeature) || (!inShipyard && worldFromShip);
        if (!vs$shouldPack) return;
        // A quad is biome-tinted only if it has a tintIndex (>=0). A grass
        // block's dirt-side faces are colorIndex == -1 even though the block
        // type maps to GRASS in BiomeColorResolvers, so without this gate we'd
        // white-out their RGB and re-tint them at fragment time, which is wrong.
        // World blocks always get resolverType=0 — biome tinting on world
        // chunks goes through sodium's stock BlockColors path (already baked
        // into the per-vertex RGB), no shipyard biome remapping.
        vs$resolverType = (inShipyard && quad.hasColor())
                ? VsVertexFlagPacker.resolverTypeFor(ctx.state())
                : 0;
        boolean isShaded = quad.hasShade();
        boolean fullAoReceiver = Block.isShapeFullBlock(ctx.state().getOcclusionShape(ctx.world(), ctx.pos()));
        boolean useProjectedAo = isShaded && fullAoReceiver;
        boolean emissive = VsVertexFlagPacker.isEmissiveQuad((BakedQuad) quad);
        vs$faceSlot = emissive
                ? VsVertexFlagPacker.FACE_FULLBRIGHT
                : VsVertexFlagPacker.faceSlot(quad.getLightFace(), useProjectedAo);
        vs$shadeFactor = VsVertexFlagPacker.standardShade(quad.getLightFace(), useProjectedAo);
        // `origin` is writeGeometry's model offset (plants' random jitter), so this is each vertex's position
        // relative to its block. Shipyard vertices only: world chunks keep their colour bit for bit.
        for (int i = 0; i < 4; i++) {
            vs$blockSideBits[i] = inShipyard
                    ? VsVertexFlagPacker.blockSideBits((float) (quad.getX(i) + origin.x),
                            (float) (quad.getY(i) + origin.y), (float) (quad.getZ(i) + origin.z))
                    : VsVertexFlagPacker.NO_BLOCK_SIDE_BITS;
        }
    }

    @WrapOperation(method = "writeGeometry",
            at = @At(value = "INVOKE",
                    target = "Lorg/embeddedt/embeddium/render/chunk/ChunkColorWriter;writeColor(IF)I",
                    remap = false))
    private int vs$packVertexColor(ChunkColorWriter writer, int origColor, float br, Operation<Integer> original,
                                   @Local(name = "srcIndex") int srcIndex) {
        if (!vs$shouldPack) return original.call(writer, origColor, br);
        if (vs$irisMode) {
            final int input = vs$resolverType > 0 ? (origColor | 0x00FFFFFF) : origColor;
            return VsVertexFlagPacker.packIrisColor(original.call(writer, input, br), vs$resolverType, vs$noAo);
        }
        // Divide out the directional shade sodium pre-multiplied so the FSH
        // can re-apply it from the actual world-space orientation (ship: via
        // u_TransformMatrix; world: identity, the face slot already maps
        // directly to a world-space normal). Ensures no double-darkening.
        float ao = vs$shadeFactor > 1e-6f ? br / vs$shadeFactor : br;
        return VsVertexFlagPacker.packColor(origColor, ao, vs$resolverType, vs$faceSlot,
                vs$blockSideBits[srcIndex], vs$noAo);
    }
}
