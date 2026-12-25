package com.skynetemu.app.games

import com.skynetemu.core.api.games.GameFeature

/** The rules for features of one game that exclude each other, as pure functions (the host and the editor both use them). */
object GameFeatureRules {
    /**
     * The feature declared before [features]`[index]` that excludes it and is on, or null. A launch starts the first feature of an exclusive pair
     * and skips the later one with [exclusionReason].
     */
    @JvmStatic
    fun blockerOf(features: List<GameFeature>, index: Int, isOn: (GameFeature) -> Boolean): GameFeature? {
        val feature = features[index]
        return features.subList(0, index).firstOrNull { it.id in feature.exclusiveWith && isOn(it) }
    }

    /** The features of a game whose components are removed in a launch: every declared feature that is not [running] in it. */
    @JvmStatic
    fun toRetire(features: List<GameFeature>, running: Set<com.skynetemu.core.api.PluginId>): List<GameFeature> =
        features.filter { it.id !in running }

    /** The features that turning [feature] on turns off: the ones it excludes that are on now. */
    @JvmStatic
    fun toTurnOff(feature: GameFeature, features: List<GameFeature>, isOn: (GameFeature) -> Boolean): List<GameFeature> =
        features.filter { it.id in feature.exclusiveWith && isOn(it) }

    /** Why [feature] does not start while [blocker] is on. */
    @JvmStatic
    fun exclusionReason(feature: GameFeature, blocker: GameFeature): String =
        "${blocker.name} is on for this shortcut. ${feature.name} and ${blocker.name} cannot run together yet: turn ${blocker.name} off first."

    /** The sentence under a switch that says turning it on turns [other] off. */
    @JvmStatic
    fun turnOffNote(feature: GameFeature, other: GameFeature): String =
        "${feature.name} and ${other.name} cannot run together yet: turning this on turns ${other.name} off."
}
