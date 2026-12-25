package com.skynetemu.app.games

import android.content.Context
import androidx.compose.runtime.Composable
import com.skynetemu.app.launch.sidecar.SidecarComponent
import com.skynetemu.app.launch.sidecar.SidecarLabels
import com.skynetemu.core.api.features.FeatureIntegration
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.api.games.GameFeature
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/** What preparing one companion program (a program that runs beside the game) came to. */
sealed interface CompanionOutcome {
    /** The feature's switch is off (or does not apply): the launch is unchanged. */
    object Off : CompanionOutcome

    /** The switch is on but cannot apply now ([reason]): the game starts without it. */
    data class Skipped(val reason: String) : CompanionOutcome

    /** Add [component] to the session before the game's own component. */
    class Run(val component: SidecarComponent) : CompanionOutcome

    /** The companion cannot be prepared: the game must not start. */
    data class Failed(val message: String) : CompanionOutcome
}

/**
 * What retiring a feature's components from the game came to: [removed] describes each thing that went, [failed] each thing that could not be
 * removed (it stays as it was). Both empty means there was nothing to remove.
 */
data class RetireOutcome(val removed: List<String> = emptyList(), val failed: List<String> = emptyList()) {
    companion object {
        @JvmField val NONE = RetireOutcome()
    }
}

/**
 * What a launch knows when it asks a game feature to prepare: the session's context and container, the shortcut, and the game's program
 * with the arguments it is started with (the host has read both from the session's command; a game feature never parses it).
 */
class GameLaunchFacts(
    val context: Context,
    val imageFs: ImageFs,
    /** The container the session is built for (a Linux session: the shortcut's settings over the container's). */
    val container: Container,
    val shortcut: Shortcut,
    val program: File,
    val arguments: List<String>,
    /** A Linux session's runtime; null in a Wine session. */
    val linuxRuntime: LinuxRuntime.Installed?,
)

/** What the shortcut editor knows before it asks a feature whether the game offers it (read off the UI thread). */
class GameEditorBase(
    val context: Context,
    val container: Container,
    val shortcut: Shortcut,
    /** The profile as the editor shows it now; null when the shortcut has none. */
    val profile: GameProfiles.Effective?,
)

/** The settings the editor changes while it is open, which decide whether a feature can run (a Linux shortcut's emulator and route). */
data class GameEditorLive(val emulatorChoice: String = "", val directRoute: Boolean = false, val rootfsInstalled: Boolean = false)

/** The feature's own shortcut extras as the editor has them now (an extra holds a text or is absent). */
interface GameFeatureValues {
    operator fun get(extra: String): String?
}

/** What a feature's custom card in the editor reads and does. The generic switch row is built from the same things. */
interface GameFeatureEnv {
    val enabled: Boolean

    /** Whether the feature can be turned on; null while the game is still being checked. */
    val support: Support?

    /** What [CompanionIntegration.read] returned (the game's files as they are), or null while loading. */
    val read: Any?
    val values: GameFeatureValues

    /** The sentence that says turning this feature on turns another off, or empty when no other feature of the game is on. */
    val exclusionNote: String

    /** Turns the feature on or off; turning it on turns the features it is [GameFeature.exclusiveWith] off. */
    fun setEnabled(on: Boolean)
    fun setValue(extra: String, value: String?)

    /** Reads the game's files and the device again (after the feature installed something). */
    fun refresh()
}

/** A feature's own editor content when the generic switch row is not enough (a choice, a download). */
interface GameFeatureCard {
    @Composable
    fun Content(env: GameFeatureEnv)
}

/**
 * What a game feature does on one platform. One interface for every platform: the launch asks [prepare], the editor asks [read] and [support].
 * A feature that runs a program beside the game returns a [CompanionOutcome]; nothing else in the app names the feature.
 */
interface CompanionIntegration : FeatureIntegration<GameFeature> {
    /** The failure dialog's title and first sentence, and the messages of the program's supervisor. */
    val labels: SidecarLabels

    /** The text under the row in the editor. */
    val footnote: String

    /** The feature's own editor content, or null for the generic switch row. */
    val card: GameFeatureCard? get() = null

    /** Starts nothing: returns what the launch should do. Called only for a shortcut whose switch is on. */
    fun prepare(facts: GameLaunchFacts): CompanionOutcome

    /**
     * Removes what the feature installed into the game (a mod in the game's folders) when the feature does not run in this launch: its switch is
     * off, or it is on but excluded or unavailable. Called before the game starts, on every launch of the game, so the game never loads the
     * component of a feature that is not running; the feature puts it back itself the next time it runs. Idempotent and cheap when there is nothing
     * to remove. A failure is reported, never thrown, and never stops the launch.
     */
    fun retire(facts: GameLaunchFacts): RetireOutcome = RetireOutcome.NONE

    /** Reads the game's files and the device for the editor (blocking: off the UI thread); null when the game does not offer the feature for this program. */
    fun read(base: GameEditorBase): Any?

    /** Whether the feature can be turned on, from what [read] returned and the editor's state now (cheap: runs while composing). */
    fun support(read: Any, live: GameEditorLive, values: GameFeatureValues): Support
}
