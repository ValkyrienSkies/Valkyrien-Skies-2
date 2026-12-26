package org.valkyrienskies.mod.mixin;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;
import org.valkyrienskies.mod.compat.LoadedMods;
import org.valkyrienskies.mod.compat.LoadedMods.FlywheelVersion;
import org.valkyrienskies.mod.compat.SodiumGeneration;
import org.valkyrienskies.mod.compat.VSRenderer;

/**
 * Used to detect Optifine and apply/not apply Optifine compatible mixins
 */
public class ValkyrienCommonMixinConfigPlugin implements IMixinConfigPlugin {

    private static VSRenderer vsRenderer = null;
    private static SodiumGeneration sodiumGeneration = null;

    /**
     * Which Sodium generation is installed. Drives both mixin selection (the two generations' mixins
     * target disjoint class names, so only one set may be applied) and the runtime dispatch in
     * {@link org.valkyrienskies.mod.compat.sodium.SodiumDispatch}.
     */
    public static SodiumGeneration getSodiumGeneration() {
        if (sodiumGeneration == null) {
            sodiumGeneration = getSodiumGenerationHelper();
        }
        return sodiumGeneration;
    }

    private static SodiumGeneration getSodiumGenerationHelper() {
        if (classExists("net.caffeinemc.mods.sodium.client.SodiumClientMod")) {
            return SodiumGeneration.MODERN;
        }
        if (classExists("me.jellysquid.mods.sodium.client.SodiumClientMod")
            || classExists("org.embeddedt.embeddium.impl.Embeddium")) {
            return SodiumGeneration.LEGACY;
        }
        return SodiumGeneration.NONE;
    }

    public static VSRenderer getVSRenderer() {
        if (vsRenderer == null) {
            vsRenderer = getVSRendererHelper();
        }
        return vsRenderer;
    }

    private static VSRenderer getVSRendererHelper() {
        //TODO remove?
        if (classExists("optifine.OptiFineTransformationService")) {
            return VSRenderer.OPTIFINE;
        } else if (getSodiumGeneration() != SodiumGeneration.NONE) {
            return VSRenderer.SODIUM;
        } else {
            return VSRenderer.VANILLA;
        }
    }

    private static boolean classExists(final String className) {
        final ClassLoader loader = ValkyrienCommonMixinConfigPlugin.class.getClassLoader();
        if (loader != null && loader.getResource(className.replace('.', '/') + ".class") != null) {
            return true;
        }
        try {
            Class.forName(className, false, ValkyrienCommonMixinConfigPlugin.class.getClassLoader());
            return true;
        } catch (final ClassNotFoundException ex) {
            return false;
        }
    }

    /**
     * Like {@link #classExists}, but finds the class file without loading the class. Use it for a class that
     * one of these mixins targets: loading it here, before the mixin is applied, fails the whole mixin config
     * with "target was loaded too early".
     */
    private static boolean classFileExists(final String className) {
        return ValkyrienCommonMixinConfigPlugin.class.getClassLoader()
            .getResource(className.replace('.', '/') + ".class") != null;
    }

    private static boolean supportsInterfaceInjections() {
        return classExists("org.sinytra.mixinbooster.MixinTransformationService");
    }

    @Override
    public void onLoad(final String s) {
        MixinExtrasBootstrap.init();
        Mixins.registerErrorHandlerClass("org.valkyrienskies.mod.mixin.ValkyrienMixinErrorHandler");
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(final String s, final String mixinClassName) {
        if (mixinClassName.contains(".mixin.feature.mixed_distances.")) {
            return Boolean.getBoolean("vs.traceMixedDistances");
        }
        final VSRenderer renderer = getVSRenderer();

        if (mixinClassName.endsWith(".fix_frustum_dead_loop.MixinFrustum") && LoadedMods.getImmersivePortals()) {
            return false;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.immersive_portals")) {
            return LoadedMods.getImmersivePortals(); // Only load this mixin if immersive portals is present
        }
        if (
            mixinClassName.equals("org.valkyrienskies.mod.mixin.client.world.MixinClientChunkCache") ||
                mixinClassName.equals("org.valkyrienskies.mod.mixin.mod_compat.vanilla_renderer.MixinViewAreaVanilla")
        ) {
            return !LoadedMods.getImmersivePortals(); // Only load this if immersive portals is NOT present
        }

        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.iris")) {
            return renderer == VSRenderer.SODIUM && classFileExists("net.irisshaders.iris.pipeline.SodiumTerrainPipeline");
        }
        // The two Sodium compat packages target disjoint class names; sodium_common targets vanilla
        // classes and is good for either generation.
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.sodium09")) {
            return getSodiumGeneration() == SodiumGeneration.MODERN;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.sodium_common")) {
            return renderer == VSRenderer.SODIUM;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.sodium.")) {
            return getSodiumGeneration() == SodiumGeneration.LEGACY;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.optifine_vanilla")) {
            return renderer == VSRenderer.VANILLA || renderer == VSRenderer.OPTIFINE;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.vanilla_renderer")) {
            return renderer == VSRenderer.VANILLA;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.optifine")) {
            return renderer == VSRenderer.OPTIFINE;
        }
        if (mixinClassName.equals("org.valkyrienskies.mod.mixin.feature.sculk.MixinVibrationSystemTicker")) {
            return supportsInterfaceInjections();
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.flywheel")) {
            // Only load this mixin if Flywheel v1 is present
            return LoadedMods.getFlywheel() == FlywheelVersion.V1;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.flywheel_renderer")) {
            // Only load this mixin if Flywheel v1 is present
            return LoadedMods.getFlywheel() == FlywheelVersion.V1;
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.old_flywheel")) {
            // Only load this mixin if Flywheel v1 is present
            return LoadedMods.getFlywheel() == FlywheelVersion.V06;
        }

        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.bluemap")) {
            // Our mixins will crash if bluemap version is NONE or 5.12(+)
            // We can't support bluemap 5.12(+) because it needs JVM 21, so that's for an addon to do.
            return LoadedMods.getBluemap().matches("^5\\.3(-.*)?$");
        }

        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.common_create.client.trackOutlines")) {
            //interactive has its own track outline stuff so disable fixed version of VS2's track outline stuff
            if (classExists("org.valkyrienskies.create_interactive.mixin.client.MixinTrackBlockOutline")) {
                MixinService.getService().getLogger("mixin")
                    .info("[VS2] found Interactive, disabling VS2's trackOutline Compat - " +
                        mixinClassName.substring(mixinClassName.lastIndexOf(".") + 1));
                return false;
            }
        }

        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.common_create")) {
            // Only load this mixin if Create is present
            return LoadedMods.getCreate() || LoadedMods.getOldCreate();
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.old_create")) {
            return LoadedMods.getOldCreate();
        }
        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.create")) {
            return LoadedMods.getCreate();
        }

        // Only load this mixin when ETF is installed
        if (mixinClassName.equals("org.valkyrienskies.mod.mixin.mod_compat.etf.MixinBlockEntity")) {
            if (!classExists("traben.entity_texture_features.utils.ETFEntity")) {
                return false;
            }
        }

        if (mixinClassName.contains("org.valkyrienskies.mod.mixin.mod_compat.alex_caves")) {
            // Only load this mixin if Alex Caves is installed
            return LoadedMods.getAlexCaves();
        }

        if (mixinClassName.equals("org.valkyrienskies.mod.mixin.mod_compat.vista.LevelRendererCameraStateMixin")) {
            return renderer == VSRenderer.VANILLA;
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
