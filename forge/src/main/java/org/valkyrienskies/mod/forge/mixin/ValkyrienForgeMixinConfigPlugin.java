package org.valkyrienskies.mod.forge.mixin;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import java.util.List;
import java.util.Set;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.LoadingModList;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.valkyrienskies.mod.compat.SodiumGeneration;
import org.valkyrienskies.mod.compat.create.GlueHookVersions;
import org.valkyrienskies.mod.mixin.ValkyrienCommonMixinConfigPlugin;

/**
 * Used to fix interact distance on forge 47.4.2 but also not break forge 47.4.0
 */
public class ValkyrienForgeMixinConfigPlugin implements IMixinConfigPlugin {

    private boolean createLoaded;
    private boolean glueHooksEnabled;
    static boolean is607orAbove = false;

    @Override
    public void onLoad(final String s) {

        createLoaded = LoadingModList.get().getModFileById("create") != null;
        if (createLoaded) {
            final DefaultArtifactVersion createVersion =
                new DefaultArtifactVersion(LoadingModList.get().getModFileById("create").versionString());
            final DefaultArtifactVersion createNewer = new DefaultArtifactVersion("6.0.7");

            glueHooksEnabled = GlueHookVersions.enabled(createVersion.toString(), false);
            is607orAbove = createVersion.compareTo(createNewer) >= 0;
        }

        MixinExtrasBootstrap.init();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(final String s, final String mixinClassName) {
        // These target me.jellysquid / Embeddium classes; Sodium 0.9's equivalents are handled by the
        // common sodium09 mixins instead.
        if (mixinClassName.contains("org.valkyrienskies.mod.forge.mixin.compat.sodium")) {
            return ValkyrienCommonMixinConfigPlugin.getSodiumGeneration() == SodiumGeneration.LEGACY;
        }

        final DefaultArtifactVersion forgeVersion = new DefaultArtifactVersion(FMLLoader.versionInfo().forgeVersion());
        final DefaultArtifactVersion forgeNewer = new DefaultArtifactVersion("47.4.2");

        // MixinIForge2Player is the mixin for forge >=47.4.2
        // MixinIForgePlayer is the original mixin, for forge <47.4.2
        if (mixinClassName.contains("MixinIForge2Player") || mixinClassName.endsWith(".MixinContainerReach")) {
            return forgeVersion.compareTo(forgeNewer) >= 0;
        }
        if (mixinClassName.contains("MixinIForgePlayer") || mixinClassName.endsWith(".MixinContainer")) {
            return forgeVersion.compareTo(forgeNewer) < 0;
        }
        if (mixinClassName.contains("MixinEmbeddiumShaderModBridge")) {
            return LoadingModList.get().getModFileById("embeddium") != null;
        }
        if (mixinClassName.contains(".compat.outofsight.")) {
            return LoadingModList.get().getModFileById("out_of_sight") != null;
        }
        if (mixinClassName.endsWith(".MixinConduitShape")) {
            return LoadingModList.get().getModFileById("enderio") != null;
        }

        if (mixinClassName.endsWith(".MixinSuperGlueSelectionHandler67")) return glueHooksEnabled && is607orAbove;
        if (mixinClassName.endsWith(".MixinSuperGlueSelectionHandler66")) return glueHooksEnabled && !is607orAbove;
        if (mixinClassName.endsWith(".MixinSuperGlueSelectionRay67")) return createLoaded && !glueHooksEnabled && is607orAbove;
        if (mixinClassName.endsWith(".MixinSuperGlueSelectionRay66")) return createLoaded && !glueHooksEnabled && !is607orAbove;

        if (LoadingModList.get().getModFileById("create") != null) {
            if (mixinClassName.contains("MixinBlockEntityRenderHelper67")) {
                return is607orAbove;
            }
            if (mixinClassName.contains("MixinBlockEntityRenderHelper66")) {
                return !is607orAbove;
            }
        }

        return true;
    }

    @Override
    public void acceptTargets(final Set<String> set, final Set<String> set1) {

    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(final String s, final ClassNode classNode, final String s1, final IMixinInfo iMixinInfo) {

    }

    @Override
    public void postApply(final String s, final ClassNode classNode, final String s1, final IMixinInfo iMixinInfo) {

    }
}
