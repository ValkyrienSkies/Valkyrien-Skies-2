package org.valkyrienskies.mod.mixin.mod_compat.sodium;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.compat.sodium.SodiumFluidOcclusion;

import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.MultiDrawBatch;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlTessellation;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import me.jellysquid.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkFogMode;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;

import org.valkyrienskies.mod.common.config.VSGameConfig;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.iris.IrisCompat;
import org.valkyrienskies.mod.compat.sodium.ShipIndirectDraw;
import org.valkyrienskies.mod.compat.sodium.SodiumCompat;

@Mixin(DefaultChunkRenderer.class)
public abstract class MixinDefaultChunkRenderer {
    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void vs$startPrograms(final CallbackInfo ci) {
        SodiumCompat.startPrograms(((ShaderChunkRendererAccessor) this).getVertexType());
    }

    @Shadow
    @Final
    private MultiDrawBatch batch;

    /**
     * Joins a ship's draws that follow each other in the vertex buffer. Sodium adds one per section and side, and the
     * driver charges for every one of them; the sides of a section are stored one after another, so the visible ones
     * often are too. Only for quads that take their indices from the shared buffer, which start at index 0 whatever the
     * draw; sorted ones have indices of their own.
     */
    @Inject(method = "render", at = @At(value = "INVOKE",
        target = "Lme/jellysquid/mods/sodium/client/gl/device/MultiDrawBatch;isEmpty()Z"), remap = false)
    private void vs$joinShipDraws(final CallbackInfo ci) {
        // Ships drawn together have theirs joined in ShipIndirectDraw.
        if (!SodiumCompat.isRenderingShip() || ShipIndirectDraw.isCollecting() || batch.size < 2) return;
        int last = 0;
        for (int i = 1; i < batch.size; i++) {
            final int count = MemoryUtil.memGetInt(batch.pElementCount + ((long) i << 2));
            final int base = MemoryUtil.memGetInt(batch.pBaseVertex + ((long) i << 2));
            final long pointer = MemoryUtil.memGetAddress(batch.pElementPointer + ((long) i << 3));
            final long lastCount = batch.pElementCount + ((long) last << 2);
            final int before = MemoryUtil.memGetInt(lastCount);
            // Six indices to a quad's four vertices.
            if (pointer == 0L && MemoryUtil.memGetAddress(batch.pElementPointer + ((long) last << 3)) == 0L
                && MemoryUtil.memGetInt(batch.pBaseVertex + ((long) last << 2)) + before / 6 * 4 == base) {
                MemoryUtil.memPutInt(lastCount, before + count);
                continue;
            }
            last++;
            MemoryUtil.memPutInt(batch.pElementCount + ((long) last << 2), count);
            MemoryUtil.memPutInt(batch.pBaseVertex + ((long) last << 2), base);
            MemoryUtil.memPutAddress(batch.pElementPointer + ((long) last << 3), pointer);
        }
        batch.size = last + 1;
    }

    /** Ships drawn together leave their draws for the one call that makes them all. */
    @WrapWithCondition(method = "render", at = @At(value = "INVOKE",
        target = "Lme/jellysquid/mods/sodium/client/render/chunk/DefaultChunkRenderer;executeDrawBatch(Lme/jellysquid/mods/sodium/client/gl/device/CommandList;Lme/jellysquid/mods/sodium/client/gl/tessellation/GlTessellation;Lme/jellysquid/mods/sodium/client/gl/device/MultiDrawBatch;)V"),
        remap = false)
    private boolean vs$drawNow(final CommandList commandList, final GlTessellation tessellation, final MultiDrawBatch draws) {
        if (!ShipIndirectDraw.isCollecting()) return true;
        ShipIndirectDraw.add(tessellation, draws);
        return false;
    }

    /** The projection is the same for every ship of a pass, so only the one that bound the program sets it. */
    @WrapWithCondition(method = "render", at = @At(value = "INVOKE",
        target = "Lme/jellysquid/mods/sodium/client/render/chunk/shader/ChunkShaderInterface;setProjectionMatrix(Lorg/joml/Matrix4fc;)V"),
        remap = false)
    private boolean vs$needsProjection(final ChunkShaderInterface shader, final Matrix4fc projection) {
        return !SodiumCompat.isRenderingShip() || SodiumCompat.shipProgramJustBound();
    }

    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lme/jellysquid/mods/sodium/client/render/chunk/ShaderChunkRenderer;begin(Lme/jellysquid/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)V"), remap = false)
    private void redirectBegin(ShaderChunkRenderer instance, TerrainRenderPass renderPass, ChunkRenderMatrices matrices) {
        Matrix4f transform = SodiumCompat.popTransform();
        ShaderChunkRendererAccessor accessor = (ShaderChunkRendererAccessor) instance;
        if (ShipIndirectDraw.isCollecting()) {
            // Nothing is drawn yet; see SodiumCompat.drawTogether. Sodium only wants an interface to set uniforms on.
            if (accessor.getActiveProgram() == null) {
                accessor.setActiveProgram(SodiumCompat.getOrCreateShipProgram(
                    new ChunkShaderOptions(ChunkFogMode.SMOOTH, renderPass, accessor.getVertexType())));
            }
            return;
        }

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
            } else {
                // Whatever listens to the ship render events between two ships may have drawn with a program of its own.
                accessor.getActiveProgram().bind();
            }

            // Per-ship uniforms (and, when just bound, the per-pass ones).
            SodiumCompat.setupShipShaderState(accessor.getActiveProgram(), matrices, transform, programBound);
            SodiumCompat.setShipProgramJustBound(programBound);

            SodiumCompat.bindListsOncePerFrame();
            if (programBound) SodiumFluidOcclusion.begin(accessor.getActiveProgram().handle());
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

            SodiumCompat.bindListsOncePerFrame();
            SodiumFluidOcclusion.begin(accessor.getActiveProgram().handle());
            return;
        }

        SodiumCompat.setShipProgramJustBound(true);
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
