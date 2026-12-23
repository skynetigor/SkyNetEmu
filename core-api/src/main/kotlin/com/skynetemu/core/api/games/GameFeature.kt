package com.skynetemu.core.api.games

import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.features.Feature

/**
 * A feature that belongs to one game: declared by the game's adapter ([GameAdapter.featureDeclarations]), never by the shared feature list.
 * It has the shape of any feature (an id, a settings schema, a declaration per platform with that platform's integration); what it adds is
 * the little the shortcut editor needs to show it without knowing the game.
 */
interface GameFeature : Feature {
    /** The short name used in sentences. */
    val name: String

    /** The title of the feature's row in the shortcut editor. */
    val title: String

    /** The line under the switch while the feature can be turned on. */
    val description: String

    /**
     * Setting name (in [settings]) to the shortcut extra it is persisted under; the switch is `"enabled"`. An extra holds "1" for on and is
     * absent for off, and is written only when the user changes it, never rewritten on load.
     */
    val legacyExtras: Map<String, String>

    /**
     * Features of the same game that cannot run together with this one. Not [conflictsWith]: a conflict means two features cannot both be
     * declared on one platform (the feature registry rejects it); these are both declared, and the user can only have one switched on.
     * Turning this one on turns the others off; a launch that finds both on starts the one declared first.
     */
    val exclusiveWith: Set<PluginId> get() = emptySet()
}
