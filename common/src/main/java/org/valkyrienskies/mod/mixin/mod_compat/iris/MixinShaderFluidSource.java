package org.valkyrienskies.mod.mixin.mod_compat.iris;

import java.util.Optional;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.compat.iris.IrisWaterShader;

/** Hands Iris each pack program with {@link IrisWaterShader}'s patches in it, whichever pack it is from. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.programs.ProgramSource", remap = false)
public abstract class MixinShaderFluidSource {
    @Shadow @Final private String name;
    @Shadow @Final private String vertexSource;
    @Shadow @Final private String geometrySource;
    @Shadow @Final private String fragmentSource;

    @Inject(method = "getFragmentSource", at = @At("RETURN"), cancellable = true)
    private void vs$patchFluidFragment(final CallbackInfoReturnable<Optional<String>> cir) {
        if (IrisWaterShader.isFullScreen(name, vertexSource, geometrySource, fragmentSource)) {
            cir.setReturnValue(cir.getReturnValue().map(IrisWaterShader::fullScreenFragment));
        } else if (IrisWaterShader.isSurface(name, vertexSource, geometrySource, fragmentSource)) {
            cir.setReturnValue(cir.getReturnValue().map(IrisWaterShader::surfaceFragment));
        }
    }

    @Inject(method = "getVertexSource", at = @At("RETURN"), cancellable = true)
    private void vs$patchFluidVertex(final CallbackInfoReturnable<Optional<String>> cir) {
        if (IrisWaterShader.isFullScreen(name, vertexSource, geometrySource, fragmentSource)) {
            cir.setReturnValue(cir.getReturnValue().map(IrisWaterShader::fullScreenVertex));
        } else if (IrisWaterShader.isSurface(name, vertexSource, geometrySource, fragmentSource)) {
            cir.setReturnValue(cir.getReturnValue().map(IrisWaterShader::surfaceVertex));
        }
    }
}
