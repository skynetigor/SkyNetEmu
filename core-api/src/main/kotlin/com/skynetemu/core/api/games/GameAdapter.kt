package com.skynetemu.core.api.games

import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlatformId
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

/** Something a game offers to a feature (for example a temporal upscaler needs motion vectors). An open set of words. */
@JvmInline
value class GameCapability(val value: String) {
    companion object {
        /** The finished frame and its motion vectors. */
        val TEMPORAL = GameCapability("temporal")
    }
}

/** What the game folder contains, as far as an adapter may look: small text files by path relative to the game's folder. */
fun interface Payload {
    /** The text of the file, or null when it is missing, is no file, or is larger than [maxBytes]. */
    fun readSmallText(relativePath: String, maxBytes: Int): String?

    companion object {
        /** A payload with no files (no game folder known). */
        val EMPTY = Payload { _, _ -> null }
    }
}

/** Finds the game's own settings (the file it writes by itself); the writing is a later slice. */
fun interface GameSettingsWriter {
    /**
     * The settings file of the game, or null when it cannot be located.
     * @param root the game's folder as the caller sees it
     * @param userDataLinks the profile's user-data links: link name to target (see the registry's `userData`)
     */
    fun settingsFile(root: String, userDataLinks: Map<String, String>): String?

    /** The game's lighting quality as its settings [text] says ("Lowest", "Low", ...), or null when the text has none or cannot be read. */
    fun lightingQuality(text: String): String? = null

    /**
     * The settings [text] changed for the temporal upscaler: the game renders at [width] x [height], with the anti-aliasing and shadow quality
     * the upscaler needs. Returns the new text, or null when the game has nothing to change.
     * @throws IllegalArgumentException when [text] cannot be read
     */
    fun withUpscalerSettings(text: String, width: Int, height: Int, antialias: String, shadows: String): String? = null
}

/** Vetoes or tunes features, emulators and drivers for a game (6a, 6b). Nothing is defined yet. */
sealed interface GamePolicy {
    object None : GamePolicy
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

    fun gameSettings(): GameSettingsWriter? = null

    /** What the game offers, for the game [ref] names, given what its folder holds. */
    fun capabilities(ref: GameRef, payload: Payload): Set<GameCapability> = emptySet()

    /** Why [capability] is not offered for [ref], in words for the user; null when this adapter has nothing specific to say. */
    fun unavailableReason(ref: GameRef, capability: GameCapability, payload: Payload): String? = null

    /** How this game's executables route (5a). */
    fun routes(): List<RouteRule> = emptyList()

    fun extensions(): List<Extension> = emptyList()

    fun policy(): GamePolicy = GamePolicy.None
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
