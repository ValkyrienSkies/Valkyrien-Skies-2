package org.valkyrienskies.mod.mixin.mod_compat.iris;

import com.google.common.collect.ImmutableSet;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ProgramFallbackResolver;
import net.irisshaders.iris.targets.RenderTargets;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.fluid.FluidParcelRenderer;
import org.valkyrienskies.mod.common.fluid.RetainedFluidRenderer;
import org.valkyrienskies.mod.compat.flooding.shaders.NativeFluidCompat;
import org.valkyrienskies.mod.compat.flooding.shaders.ShaderFluidFog;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class MixinExteriorFluidFog {
    @Shadow @Final private RenderTargets renderTargets;
    @Shadow @Final private ProgramFallbackResolver resolver;
    @Shadow @Final private ImmutableSet<Integer> flippedAfterTranslucent;
    @Unique private GlFramebuffer vs$fogFramebuffer;
    @Unique private int vs$fogTarget;

    @Unique
    private int vs$primaryTarget(final ProgramId pass) {
        final var source = resolver.resolveNullable(pass);
        if (source == null || source.getDirectives().hasUnknownDrawBuffers()) return 0;
        final int[] targets = source.getDirectives().getDrawBuffers();
        return targets.length == 0 ? 0 : targets[0];
    }

    @Inject(method = "beginTranslucents", at = @At("HEAD"))
    private void vs$prepareShaderFluidFog(final CallbackInfo ci) {
        if (NativeFluidCompat.active()) {
            RetainedFluidRenderer.renderOpaqueShaderFrame();
            FluidParcelRenderer.renderOpaqueShaderFrame();
        }
        ShaderFluidFog.prepare();
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void vs$clearShaderFluidFog(final CallbackInfo ci) {
        ShaderFluidFog.clear();
    }

    @Inject(method = "beginTranslucents", at = @At("RETURN"))
    private void vs$fogBeforeTranslucents(final CallbackInfo ci) {
        if (vs$fogFramebuffer == null) {
            final int terrain = vs$primaryTarget(ProgramId.Terrain);
            if (terrain > 0 && terrain == vs$primaryTarget(ProgramId.Water) && renderTargets.get(terrain) != null) {
                vs$fogTarget = terrain;
            }
        }
        final var color = renderTargets.get(vs$fogTarget);
        if (color == null) return;
        final int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        final int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            if (vs$fogFramebuffer == null) {
                vs$fogFramebuffer = renderTargets.createGbufferFramebuffer(flippedAfterTranslucent, new int[]{vs$fogTarget});
            }
            ShaderFluidFog.render(vs$fogFramebuffer.getId(), color.getWidth(), color.getHeight());
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, vs$fogFramebuffer.getId());
            RetainedFluidRenderer.renderShaderFrame();
            FluidParcelRenderer.renderShaderFrame();
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        }
    }
}
