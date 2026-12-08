package com.skynetemu.core.features

import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.features.HudPlugin
import com.skynetemu.core.api.features.InputKind
import com.skynetemu.core.api.features.InputPlugin

/** The input plugins [path] offers (declared with an integration), in declaration order. */
fun FeatureRegistry.inputs(path: PlatformId): List<InputPlugin> =
    declarations(path).filter { it.supported }.mapNotNull { it.feature as? InputPlugin }

/** The input plugin of [kind] that [path] offers, or null when it declares none. */
fun FeatureRegistry.input(path: PlatformId, kind: InputKind): InputPlugin? = inputs(path).firstOrNull { it.inputKind == kind }

/** The HUD [path] offers, or null when it declares none. */
fun FeatureRegistry.hud(path: PlatformId): HudPlugin? =
    declarations(path).filter { it.supported }.firstNotNullOfOrNull { it.feature as? HudPlugin }
