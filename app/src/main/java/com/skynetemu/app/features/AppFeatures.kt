package com.skynetemu.app.features

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.features.FeatureRegistry

/**
 * The one feature registry of the app: the single place that assembles every path's declarations (upscalers, frame generation, HUD,
 * inputs). Each feature file keeps its plugin definitions and its own per-path declaration lists; this object concatenates them
 * per path, so the registry's construction checks (duplicate ids, missing dependencies, conflicts, undeclared fallbacks) run over
 * all features together. A new shared feature adds its declarations here and nowhere else;
 * the features of one game are declared by that game's adapter (see `GameFeatureHost`), not here.
 */
object AppFeatures {
    @JvmField
    val registry = FeatureRegistry(
        mapOf(
            ProgramRoutes.LINUX to UpscalerFeatures.linuxDeclarations + FrameGenerationFeatures.linuxDeclarations +
                HudInputFeatures.linuxDeclarations,
            ProgramRoutes.WINDOWS to UpscalerFeatures.windowsDeclarations + FrameGenerationFeatures.windowsDeclarations +
                HudInputFeatures.windowsDeclarations,
        )
    )
}
