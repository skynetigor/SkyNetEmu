package com.skynetemu.app.games

import android.content.Context
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/** Whether something a renderer needs is there. */
sealed interface NeedState {
    object Ready : NeedState

    /** Not there, and the app can see to it: [what] names it for the person; [download] is the size in bytes, 0 when only a setting changes. */
    data class Missing(val what: String, val download: Long = 0) : NeedState

    /** It cannot be had on this device or in this environment. */
    data class Impossible(val reason: String) : NeedState
}

/** Something a renderer needs besides the game (a DirectX translation, a library). */
interface RendererNeed {
    fun state(context: Context, shortcut: Shortcut): NeedState

    /** Sees to it: may download, and changes the extras of [shortcut] (the caller saves them). Not on the UI thread. */
    @Throws(IOException::class)
    suspend fun provide(context: Context, shortcut: Shortcut)

    /** Why a start without it is known to fail, or null when the game may be started anyway. */
    fun launchProblem(context: Context, shortcut: Shortcut): String? = null

    /** Puts it in place for a start with this renderer. */
    @Throws(IOException::class)
    fun prepare(launch: WindowsGameLaunch) {}
}

/** One graphics API of a game. [id] is the game's own word for it. */
class GameRenderer(val id: String, val name: String, val needs: List<RendererNeed> = emptyList())

/** What a shortcut's arguments say about the renderer. */
sealed interface RendererChoice {
    object Auto : RendererChoice
    data class Chosen(val id: String) : RendererChoice

    /** An argument the game does not understand; the game is started as with [Auto]. */
    data class Invalid(val text: String) : RendererChoice
}

/** The renderers of one game. The choice is kept in the shortcut's own arguments, so it is what a person sees and types there. */
interface GameRenderers {
    /** What this program and version of the game can be started with, best known first. Reads the game's files. */
    fun choices(launch: WindowsGameLaunch): List<GameRenderer>

    /** The id of the one used when nothing is chosen. */
    fun auto(launch: WindowsGameLaunch): String

    fun chosen(arguments: String): RendererChoice

    /** [arguments] with the renderer [id], or with none for null. */
    fun withRenderer(arguments: String, id: String?): String
}

/** What a screen shows: the renderers with what stands in the way of each, and the current choice. */
class RendererOptions(val options: List<Option>, val choice: RendererChoice, val autoName: String) {
    class Option(val renderer: GameRenderer, val missing: List<NeedState.Missing>, val impossible: String?) {
        val download: Long get() = missing.sumOf { it.download }
    }

    val currentName: String
        get() = (choice as? RendererChoice.Chosen)?.let { c -> options.firstOrNull { it.renderer.id == c.id }?.renderer?.name ?: c.id } ?: "Auto ($autoName)"
}

/** The one place screens and the launch meet the renderers a game's adapter declares. It names no game. */
object GameRendererHost {
    private const val ARGUMENTS = "execArgs"

    private fun launchOf(context: Context, shortcut: Shortcut): WindowsGameLaunch? {
        if (shortcut.container.isLinux) return null
        val program = GameFolder.unixExePath(ImageFs.find(context), shortcut.container, shortcut.path) ?: return null
        return WindowsGameLaunch(context, shortcut.container, shortcut, File(program))
    }

    /** What the shortcut's game can be started with, or null when there is nothing to choose. Reads files: off the UI thread. */
    @JvmStatic
    fun options(context: Context, shortcut: Shortcut): RendererOptions? {
        val launch = launchOf(context, shortcut) ?: return null
        val renderers = GameAdapters.forWindowsProgram(launch.program)?.renderers() ?: return null
        val choices = renderers.choices(launch)
        if (choices.size < 2) return null
        val auto = renderers.auto(launch)
        return RendererOptions(
            choices.map { r ->
                val states = r.needs.map { it.state(context, shortcut) }
                RendererOptions.Option(r, states.filterIsInstance<NeedState.Missing>(), states.filterIsInstance<NeedState.Impossible>().firstOrNull()?.reason)
            },
            renderers.chosen(shortcut.getExtra(ARGUMENTS)), choices.firstOrNull { it.id == auto }?.name ?: auto,
        )
    }

    /** Chooses [option] (null: Auto) for the shortcut and sees to what it needs; the shortcut is saved only when all of it worked. */
    @Throws(IOException::class)
    suspend fun choose(context: Context, shortcut: Shortcut, option: RendererOptions.Option?) {
        val launch = launchOf(context, shortcut) ?: return
        val renderers = GameAdapters.forWindowsProgram(launch.program)?.renderers() ?: return
        for (need in option?.renderer?.needs.orEmpty()) if (need.state(context, shortcut) is NeedState.Missing) need.provide(context, shortcut)
        shortcut.putExtra(ARGUMENTS, renderers.withRenderer(shortcut.getExtra(ARGUMENTS), option?.renderer?.id).ifBlank { null })
        shortcut.saveData()
    }

    /**
     * Before a start with [arguments] (the ones the adapter made): puts what the renderer needs in place. Returns a note for the person, or null.
     * @throws IllegalArgumentException with the message for the person when the game is known not to start like this
     */
    @JvmStatic
    @Throws(IOException::class)
    fun prepareLaunch(launch: WindowsGameLaunch, arguments: String): String? {
        val context = launch.context ?: return null
        val shortcut = launch.shortcut ?: return null
        val renderers = GameAdapters.forWindowsProgram(launch.program)?.renderers() ?: return null
        val choices = renderers.choices(launch)
        val used = (renderers.chosen(arguments) as? RendererChoice.Chosen)?.id ?: renderers.auto(launch)
        val renderer = choices.firstOrNull { it.id == used }
        for (need in renderer?.needs.orEmpty()) {
            need.launchProblem(context, shortcut)?.let { throw IllegalArgumentException(it) }
            need.prepare(launch)
        }
        val typed = renderers.chosen(shortcut.getExtra(ARGUMENTS)) as? RendererChoice.Invalid ?: return null
        return "\"${typed.text}\" is not a renderer of this game. It starts with ${renderer?.name ?: used}."
    }
}
