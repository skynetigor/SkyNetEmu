package com.skynetemu.core.api.games

import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.core.api.routing.RouteRule

/**
 * Which game a launch is for, as far as the caller knows it. Every part is optional because the callers know different things: a launch
 * knows the program it starts, a settings screen knows the registry profile and its version.
 */
data class GameRef(
    val platform: PlatformId,
    val gameId: GameId? = null,
    val version: String? = null,
    /** The program as the caller names it (a path); not checked for existence. */
    val program: String? = null,
    /** The Steam app id when the caller starts a Steam game by it (the direct FEX bridge does). */
    val steamAppId: String? = null,
)

/** Vetoes or tunes features, emulators and drivers for a game (6a, 6b). Nothing is defined yet. */
sealed interface GamePolicy {
    object None : GamePolicy
}

/** One on-screen layout of a game: the app's asset `inputcontrols/games/<adapter id>/<id>.json`. [formerNames]: what the same layout was called before. */
data class ControlLayout(val id: String, val name: String, val formerNames: List<String> = emptyList()) {
    init { require(Regex("[a-z0-9][a-z0-9-]*").matches(id)) { "invalid layout id '$id'" } }
}

/**
 * The on-screen controls made for one game. They are offered in that game only and cannot be changed (a person clones one to make their own).
 * The first layout is the one the game starts with; [label] is the game's short name for the lists.
 */
data class GameControls(val label: String, val layouts: List<ControlLayout>) {
    init { require(layouts.isNotEmpty() && layouts.map { it.id }.toSet().size == layouts.size) { "a game's controls need layouts with different ids" } }
}

/**
 * What one game needs on top of the shared launch, per game and platform. Every hook has a default that changes nothing, so an adapter
 * lists only what its game needs. Shared code asks the [GameAdapterRegistry]; it never checks for a game itself.
 */
interface GameAdapter {
    /** Stable id; also the prefix of the step ids this adapter's contributions get in a plan's provenance. */
    val id: AdapterId

    /** True when this adapter is for the game of [ref]. Pure: no files are read. */
    fun matches(ref: GameRef): Boolean

    fun launchSteps(): List<LaunchStep> = emptyList()

    /**
     * Variables the game needs unless the shortcut or the container already set them (the caller writes a name only when the plan has
     * none). [LaunchContext.game] says which program the launch is for.
     */
    fun environment(ctx: LaunchContext): Map<String, String> = emptyMap()

    /** How this game's executables route (5a). */
    fun routes(): List<RouteRule> = emptyList()

    fun extensions(): List<Extension> = emptyList()

    fun policy(): GamePolicy = GamePolicy.None

    /** The on-screen controls made for this game, or null when it has none of its own. */
    fun controls(): GameControls? = null

    /**
     * The features of this game on [platform] ([GameFeature]s with that platform's integration), in the order they run at launch. Nothing
     * outside the adapter names them: the app's game-feature host asks here, for the editor and for the launch.
     */
    fun featureDeclarations(platform: PlatformId): List<FeatureDeclaration> = emptyList()
}

/**
 * The adapters of the games the app knows. [find] returns the one that matches; two matching adapters are a bug in the declaration and
 * fail loudly instead of picking one.
 */
class GameAdapterRegistry(adapters: List<GameAdapter>) {
    private val adapters: List<GameAdapter> = adapters.toList()

    init {
        val ids = this.adapters.map { it.id }
        require(ids.toSet().size == ids.size) { "two game adapters share an id: $ids" }
    }

    fun all(): List<GameAdapter> = adapters

    /** The adapter for [ref], or null when the game has none (it then gets the shared behaviour only). */
    fun find(ref: GameRef): GameAdapter? {
        val found = adapters.filter { it.matches(ref) }
        check(found.size <= 1) { "more than one game adapter matches $ref: ${found.map { it.id }}" }
        return found.firstOrNull()
    }

    /** Routes of every adapter, in registration order. */
    fun routes(): List<RouteRule> = adapters.flatMap { it.routes() }
}
