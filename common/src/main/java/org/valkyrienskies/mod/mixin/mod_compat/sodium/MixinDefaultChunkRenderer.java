package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.sodium.SodiumFluidOcclusion;

import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import me.jellysquid.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkFogMode;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;

import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;

@Mixin(DefaultChunkRenderer.class)
public abstract class MixinDefaultChunkRenderer {
    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lme/jellysquid/mods/sodium/client/render/chunk/ShaderChunkRenderer;begin(Lme/jellysquid/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)V"), remap = false)
    private void redirectBegin(ShaderChunkRenderer instance, TerrainRenderPass renderPass, ChunkRenderMatrices matrices) {
        Matrix4f transform = SodiumCompat.popTransform();
        ShaderChunkRendererAccessor accessor = (ShaderChunkRendererAccessor) instance;

        // Under Iris/Oculus the VS programs stay in use only while the pack has no terrain programs of its own. A pack
        // terrain shader owns its samplers, images and framebuffer, and swapping it for a VS program breaks all of
        // them; the VS features reach those packs by patching the pack's shaders (IrisTerrainLightingShader) instead.
        boolean irisOwnsTerrain = LoadedMods.getIris() && IrisCompat.hasTerrainShaderOverride();
        // A ship portrait is the exception: it draws into the caller's framebuffer, which a pack's G-buffer program
        // cannot, so it always takes the VS ship program. That program reads the pack's meshes too — Oculus's
        // extended vertex format keeps Sodium's four base attributes at the same offsets and encodings, and only
        // appends its own, which the VS program does not declare.
        boolean portrait = SodiumCompat.isRenderingPortrait();
        boolean wantShip = SodiumCompat.isRenderingShip()
            && (portrait || (!irisOwnsTerrain && SodiumCompat.anyShipShaderFeatureEnabled()));
        boolean wantWorld = !SodiumCompat.isRenderingShip() && !irisOwnsTerrain && SodiumCompat.shouldUseWorldFromShipShader();
        // The lists are deleted while ship-to-world lighting is off; binding them would recreate them.
        boolean lighting = org.valkyrienskies.mod.common.config.VSGameConfig.CLIENT.isShipToWorldLightingEnabled();

        if (wantShip) {
            ChunkShaderOptions options = new ChunkShaderOptions(ChunkFogMode.SMOOTH, renderPass, accessor.getVertexType());
            accessor.setActiveProgram(SodiumCompat.getOrCreateShipProgram(options));

            final boolean programBound = SodiumCompat.needsShipProgramBind(renderPass);
            if (programBound) {
                SodiumCompat.drawingPass(renderPass).startDrawing();
                accessor.getActiveProgram().bind();
                SodiumCompat.recordShipProgramBound(renderPass);
            }

            // Per-ship uniforms (and, when just bound, the per-pass ones).
            SodiumCompat.setupShipShaderState(accessor.getActiveProgram(), matrices, transform, programBound);

            if (lighting && SodiumCompat.needsListRebind()) {
                SodiumCompat.getShipEmitterList().bind(SodiumCompat.SHIP_EMITTER_LIST_TEXTURE_UNIT);
                SodiumCompat.getWorldFromShipStorage().bind(
                    SodiumCompat.WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT,
                    SodiumCompat.WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
                SodiumCompat.getShipOccluderList().bind(SodiumCompat.SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
                SodiumCompat.recordListsBound();
            }
            SodiumFluidOcclusion.begin(accessor.getActiveProgram().handle());
            return;
        }

        if (wantWorld) {
            ChunkShaderOptions options = new ChunkShaderOptions(ChunkFogMode.SMOOTH, renderPass, accessor.getVertexType());
            accessor.setActiveProgram(SodiumCompat.getOrCreateWorldProgram(options));

            if (SodiumCompat.needsWorldProgramBind(renderPass)) {
                SodiumCompat.drawingPass(renderPass).startDrawing();
                accessor.getActiveProgram().bind();
                SodiumCompat.recordWorldProgramBound(renderPass);
            }

            SodiumCompat.setupWorldShaderState(accessor.getActiveProgram(), matrices);

            if (lighting && SodiumCompat.needsListRebind()) {
                SodiumCompat.getShipEmitterList().bind(SodiumCompat.SHIP_EMITTER_LIST_TEXTURE_UNIT);
                SodiumCompat.getWorldFromShipStorage().bind(
                    SodiumCompat.WORLD_FROM_SHIP_SECTIONS_TEXTURE_UNIT,
                    SodiumCompat.WORLD_FROM_SHIP_LUT_TEXTURE_UNIT);
                SodiumCompat.getShipOccluderList().bind(SodiumCompat.SHIP_OCCLUDER_LIST_TEXTURE_UNIT);
                SodiumCompat.recordListsBound();
            }
            SodiumFluidOcclusion.begin(accessor.getActiveProgram().handle());
            return;
        }

        SodiumCompat.recordVanillaBound(renderPass);
        ((ShaderChunkRendererAccessor) this).invokeBegin(renderPass);
        // Fluid occlusion patches whichever program Sodium just bound, so hand that one over rather than
        // reading whatever happens to be current.
        if (!irisOwnsTerrain) {
            final var activeProgram = accessor.getActiveProgram();
            if (activeProgram != null) {
                SodiumFluidOcclusion.begin(activeProgram.handle());
                return;
            }
        }
        SodiumFluidOcclusion.begin();
    }

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
        target = "Lme/jellysquid/mods/sodium/client/render/chunk/ShaderChunkRenderer;end(Lme/jellysquid/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)V"), index = 0, remap = false)
    private TerrainRenderPass vs$endShipPass(TerrainRenderPass source) {
        return SodiumCompat.drawingPass(source);
    }

    @Inject(method = "render", at = @At("RETURN"), remap = false)
    private void vs$restoreFluidTextures(final CallbackInfo ci) {
        SodiumFluidOcclusion.end();
    }

    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lme/jellysquid/mods/sodium/client/render/chunk/ShaderChunkRenderer;end(Lme/jellysquid/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)V"), remap = false)
    private void redirectEnd(ShaderChunkRenderer instance, TerrainRenderPass renderPass) {
        if (!SodiumCompat.isLastShipInBatch()) {
            // Another ship's render() call is coming right after this one in
            // the same pass — skip tearing down shader state we're about to
            // need again immediately. Mirrors the begin() elision: together
            // these collapse a per-ship begin/end pair into one real
            // begin/end for the whole batch.
            return;
        }
        if (SodiumCompat.isRenderingPortrait()) {
            // Sodium's own end(), written out: Oculus hooks end() and binds the main framebuffer whenever a pack
            // is loaded, even when its program was never used, which would send the rest of the portrait into
            // the world's framebuffer.
            final ShaderChunkRendererAccessor accessor = (ShaderChunkRendererAccessor) this;
            accessor.getActiveProgram().unbind();
            accessor.setActiveProgram(null);
            renderPass.endDrawing();
            SodiumCompat.programEnded();
            return;
        }
        ((ShaderChunkRendererAccessor) this).invokeEnd(renderPass);
        SodiumCompat.programEnded();
    }
}
