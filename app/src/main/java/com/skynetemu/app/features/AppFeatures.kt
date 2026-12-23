package com.skynetemu.app.features

import com.skynetemu.app.earth.earthLinuxDeclarations
import com.skynetemu.app.earth.earthWindowsDeclarations
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.features.FeatureRegistry

/**
 * The one feature registry of the app: the single place that assembles every path's declarations (upscalers, frame generation, HUD,
 * inputs, BeamMP and BeamNG.Earth). Each feature file keeps its plugin definitions and its own per-path declaration lists; this object concatenates them
 * per path, so the registry's construction checks (duplicate ids, missing dependencies, conflicts, undeclared fallbacks) run over
 * all features together. A new feature adds its declarations here and nowhere else.
 */
object AppFeatures {
    @JvmField
    val registry = FeatureRegistry(
        mapOf(
            ProgramRoutes.LINUX to UpscalerFeatures.linuxDeclarations + FrameGenerationFeatures.linuxDeclarations +
                HudInputFeatures.linuxDeclarations + BeamMpFeatures.linuxDeclarations + earthLinuxDeclarations,
            ProgramRoutes.WINDOWS to UpscalerFeatures.windowsDeclarations + FrameGenerationFeatures.windowsDeclarations +
                HudInputFeatures.windowsDeclarations + BeamMpFeatures.windowsDeclarations + earthWindowsDeclarations,
        )
    )
}
