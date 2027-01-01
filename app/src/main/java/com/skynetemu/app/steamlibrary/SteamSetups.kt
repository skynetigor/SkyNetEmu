package com.skynetemu.app.steamlibrary

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.platform.AppPlatforms
import com.skynetemu.app.platform.SteamWindowsGames
import com.skynetemu.app.steam.SteamErrors
import com.winlator.cmod.inputcontrols.ControlsCatalog
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.LinuxComponents
import com.winlator.cmod.linux.LinuxRuntimeInstaller
import com.winlator.cmod.linux.LinuxSteamGames
import com.winlator.cmod.steam.SteamContainer
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Makes the environment and settings of a platform the first time a version is used on it. Nothing is made before somebody wants it. One at a time, and it goes on when the
 * page that asked for it is left.
 */
object SteamSetups {
    /** [failure] says why it did not work; else [text] is what is being done. */
    class State(val text: String, val failure: String? = null)

    private const val TAG = "SteamSetups"
    private val mutableStates = MutableStateFlow<Map<String, State>>(emptyMap())
    /** What is being made or could not be, by [key]. */
    val states: StateFlow<Map<String, State>> get() = mutableStates
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-setup").apply { isDaemon = true } }

    fun key(appId: Long, way: SteamWay): String = key(appId, way.copyId, way.platform)

    fun state(appId: Long, way: SteamWay): State? = mutableStates.value[key(appId, way)]

    private fun key(appId: Long, copyId: String, platform: String): String = "$appId|$copyId|$platform"

    /** Makes the setup of [way]; [done] gets its shortcut's path on the main thread (not called when it fails: the state says why). Does nothing while it is being made. */
    fun make(context: Context, game: SteamGame, way: SteamWay, done: (String) -> Unit) {
        val files = way.files ?: return
        val key = key(game.appId, way)
        synchronized(this) {
            if (mutableStates.value[key]?.failure == null && mutableStates.value.containsKey(key)) return
            mutableStates.value += key to State("Preparing ${way.label} for this game…")
        }
        val app = context.applicationContext
        val controls = game.default.defaultWay.setup?.path
        worker.execute {
            val path = try {
                val progress = { text: String -> mutableStates.value += key to State(text) }
                val file = if (way.platform == SteamPlatforms.LINUX) linux(app, files, progress) else SteamWindowsGames.make(app, files, way.program, way.platform, setupName(game, files, way), progress)
                keepControls(app, controls, file)
                file.path
            } catch (e: IOException) {
                Log.w(TAG, "No ${way.platform} setup for ${game.name}: ${e.message}")
                SteamErrors.report(SteamErrors.SETUP, e, game.appId, listOf(game.name))
                mutableStates.value += key to State("", e.message ?: "It did not work.")
                return@execute
            } catch (e: RuntimeException) {
                Log.w(TAG, "No ${way.platform} setup for ${game.name}", e)
                SteamErrors.report(SteamErrors.SETUP, e, game.appId, listOf(game.name))
                mutableStates.value += key to State("", "${way.label} could not be prepared: ${e.message ?: e.javaClass.simpleName}")
                return@execute
            }
            SteamGameLibrary.reload(app)
            mutableStates.value -= key
            Handler(Looper.getMainLooper()).post { SteamWindowsGames.onShortcutsMade?.run(); done(path) }
        }
    }

    /**
     * Downloads what the settings of a just made Linux shortcut name and the device does not have, so that the game can be played at once; the game's page shows it. Safe to call
     * while the shortcuts are being read: nothing is looked at before the worker gets to it.
     */
    @JvmStatic
    fun complete(context: Context, container: Container, shortcutFile: File, appId: Long, copyId: String) {
        val app = context.applicationContext
        val key = key(appId, copyId, SteamPlatforms.LINUX)
        worker.execute {
            try {
                val shortcut = Shortcut(container, shortcutFile)
                if (LinuxComponents.missing(app, container, shortcut).isEmpty()) return@execute
                mutableStates.value += key to State("Getting it ready to play…")
                components(app, container, shortcut) { mutableStates.value += key to State(it) }
                mutableStates.value -= key
            } catch (e: IOException) {
                Log.w(TAG, "${shortcutFile.name} is not complete: ${e.message}")
                SteamErrors.report(SteamErrors.SETUP, e, appId, listOf(shortcutFile.nameWithoutExtension))
                mutableStates.value += key to State("", e.message ?: "It did not work.")
            } catch (e: RuntimeException) {
                // The start of the game looks again.
                Log.w(TAG, "Cannot complete ${shortcutFile.name}", e)
                SteamErrors.report(SteamErrors.SETUP, e, appId, listOf(shortcutFile.nameWithoutExtension))
                mutableStates.value -= key
            }
        }
    }

    /** Takes away why something failed: it is tried in another way now. */
    fun forget(key: String) { if (mutableStates.value[key]?.failure != null) mutableStates.value -= key }

    /** The same for everything of a game: the person signed in, which can be what was missing. */
    fun forget(appId: Long) = mutableStates.update { states -> states.filterNot { (key, state) -> key.startsWith("$appId|") && state.failure != null } }

    private fun components(context: Context, container: Container, shortcut: Shortcut, progress: (String) -> Unit) =
        LinuxComponents.install(context, container, shortcut) { text, percent -> progress("$text ($percent %)…") }

    /** What the lists of runtimes and drivers call it ("used by ..."). */
    private fun setupName(game: SteamGame, files: InstalledSteamGame, way: SteamWay): String {
        val version = game.versions.firstOrNull { v -> v.files.any { it.copyId == files.copyId } }?.label.orEmpty()
        return SteamWindowsGames.shortcutName(game.name + (if (game.versions.size > 1 && version.isNotEmpty()) " $version" else "") + " (${way.label})")
    }

    /** The on-screen controls are the game's, whatever it runs on. Drivers and Proton are not taken over: those of one platform are wrong for another. */
    private fun keepControls(context: Context, from: String?, to: File) {
        val old = from?.let { SteamGameLibrary.shortcut(context, it) } ?: return
        val shortcut = SteamGameLibrary.shortcut(context, to.path) ?: return
        val extras = listOf(ControlsCatalog.EXTRA, ControlsCatalog.LEGACY_EXTRA)
        if (extras.any { shortcut.getExtra(it).isNotEmpty() } || extras.all { old.getExtra(it).isEmpty() }) return
        for (extra in extras) shortcut.putExtra(extra, old.getExtra(extra).ifEmpty { null })
        shortcut.saveData()
    }

    private fun linux(context: Context, files: InstalledSteamGame, progress: (String) -> Unit): File {
        progress("Getting the Linux environment…")
        val manager = ContainerManager(context)
        val container = AppPlatforms.steam().containers().ensure(context, manager) ?: environment(context, manager, progress)
        // The game's own download fetches it too, after the game: not twice at the same time.
        if (!SteamDownloads.exists(files.appId, files.copyId)) valvesRuntime(context, progress)
        progress("Adding the game…")
        val file = LinuxSteamGames.addShortcut(context, container, files.appId.toString(), files.copyId) ?: throw IOException("The game's files were not found.")
        components(context, container, Shortcut(container, file), progress)
        return file
    }

    /** Downloads what the one Linux container of the app is made of, and makes it. What only some games need comes with their shortcut ([components]). */
    private fun environment(context: Context, manager: ContainerManager, progress: (String) -> Unit): Container {
        val tried = HashSet<String>()
        while (true) {
            // Looked at again before each part: another screen can install the same ones meanwhile.
            val plan = SteamContainer.plan(context, false)
            val part = plan.install.firstOrNull { it.id !in tried }
            val problem = plan.error ?: if (part == null) null else {
                tried += part.id
                LinuxRuntimeInstaller.install(context, part) { phase, percent -> progress("${LinuxComponents.action(phase)} ${part.name} ($percent %)…") }?.let { "${part.name} could not be installed: $it." }
            }
            if (problem != null) {
                Log.w(TAG, "No Linux environment for a Steam game: $problem")
                throw IOException("The Linux environment, which this game needs, is not complete. $problem")
            }
            if (part == null) return AppPlatforms.steam().containers().ensure(context, manager) ?: throw IOException("The Linux environment could not be made.")
        }
    }

    /** Valve's scout runtime, which Linux games were built against. A download that was started for Linux fetches it itself; these files can have come another way. */
    private fun valvesRuntime(context: Context, progress: (String) -> Unit) {
        val library = SteamLinuxTools.library(context) ?: return
        if (SteamLinuxTools.scoutInstalled(library)) return
        progress("Getting Valve's Linux runtime…")
        val session = SteamLibraryHub.acquire(context)
        val plan = try { SteamLinuxTools.planScout(session, library) } finally { SteamLibraryHub.release() }
        if (plan !is SteamInstallPlan) return
        SteamDownloads.start(context, plan)
        val id = SteamDownloads.id(plan.appId, plan.copyId)
        while (true) {
            when (val state = DownloadCenter.entry(id)?.state) {
                is DownloadState.Done -> return
                is DownloadState.Running -> progress("Downloading Valve's Linux runtime" + if (state.total > 0) " (${state.done * 100 / state.total} %)…" else "…")
                DownloadState.Queued -> progress("Valve's Linux runtime waits for the download before it…")
                else -> throw IOException("Valve's Linux runtime, which this game needs, was not downloaded. Continue it in Downloads, then try again.")
            }
            Thread.sleep(500)
        }
    }
}
