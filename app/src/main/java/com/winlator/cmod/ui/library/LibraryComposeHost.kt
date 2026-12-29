package com.winlator.cmod.ui.library

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.winlator.cmod.MainActivity
import com.winlator.cmod.ui.applyAppFullscreen
import com.winlator.cmod.ui.theme.WinZTheme
import java.util.concurrent.atomic.AtomicInteger

@Immutable
data class LibraryItem @JvmOverloads constructor(
    val id: String,
    val shortcutPath: String,
    val name: String,
    val containerName: String,
    val coverPath: String?,
    val bannerPath: String?,
    val iconPath: String?,
    val fallbackIcon: Bitmap?,
    val favorite: Boolean,
    val lastRunAt: Long,
    /** A game of the Steam client (or the client itself): the card shows a Steam badge. */
    val steam: Boolean = false,
    /** Installed version detected using the game profile, empty when unknown. */
    val version: String = "",
    val steamClient: Boolean = false,
    val manual: Boolean = false,
    val testApp: Boolean = false,
    val isLinux: Boolean? = null,
    /** The Steam app id of an installed Steam game (a Steam shortcut of either platform), 0 for other shortcuts. */
    val steamAppId: Long = 0,
    /** A game the Steam account owns, in the Owned list of the Steam tab: its page (versions, install) opens on a tap. 0 for shortcuts. */
    val ownedAppId: Long = 0,
    /** A Steam game the app installed: the menu's last action deletes its files ("Delete game files") instead of removing a shortcut. */
    val deletable: Boolean = false,
    /** Which copy of the Steam game a shortcut starts or a download makes; "" for the main one. */
    val steamCopyId: String = "",
    /** A Steam download that has no shortcut yet, by its id in the download center: shown in the Installed list of the Steam tab with its progress. Empty for everything else. */
    val downloadId: String = "",
    /** For an [ownedAppId] tile: a version of the game is installed. */
    val ownedInstalled: Boolean = false,
    /** When the app installed the Steam game (milliseconds), 0 when it did not: a new game is not last in the list only because it was never started. */
    val installedAt: Long = 0
) {
    /** It opens a page instead of starting something: a game of the Owned list, or a download. */
    val isPage: Boolean get() = ownedAppId != 0L || downloadId.isNotEmpty()

    /** The copy of the Steam game it stands for, or null when it is no Steam game's. */
    val steamKey: String? get() = if (steamAppId == 0L) null else com.skynetemu.app.steamlibrary.SteamCopies.key(steamAppId, steamCopyId)
}

@Stable
interface LibraryCallbacks {
    fun onOpen(shortcutPath: String)
    fun onRun(shortcutPath: String)
    fun onGridViewChanged(gridView: Boolean)
    fun onAction(shortcutPath: String, action: String)
    fun onArtworkNeeded(shortcutPath: String, kind: String)
}

class LibraryComposeController internal constructor(
    private val context: Context,
    private val items: MutableState<List<LibraryItem>>,
    private val grid: MutableState<Boolean>,
    private val query: MutableState<String>,
    private val selectedShortcutPath: MutableState<String?>,
    private val sessionState: Bundle
) {
    private val statePreferences = context.getSharedPreferences("library_compose_state", Context.MODE_PRIVATE)
    private val metadataGeneration = AtomicInteger(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun setItems(value: List<LibraryItem>) {
        val snapshot = value.toList()
        items.value = snapshot
        val generation = metadataGeneration.incrementAndGet()
        Thread {
            val resolved = resolveLibraryMetadata(context, snapshot)
            mainHandler.post {
                if (metadataGeneration.get() == generation) items.value = resolved
            }
        }.start()
    }

    fun setGridView(value: Boolean) { grid.value = value }
    fun dispose() { metadataGeneration.incrementAndGet() }
    fun setSearchQuery(value: String?) {
        query.value = value.orEmpty()
        sessionState.putString("query", query.value)
    }

    fun setSelectedShortcutPath(value: String?) {
        selectedShortcutPath.value = value
        sessionState.putString("selected_shortcut_path", value)
        statePreferences.edit().apply {
            if (value.isNullOrEmpty()) remove("selected_shortcut_path")
            else putString("selected_shortcut_path", value)
        }.apply()
    }
}

class LibraryComposeBinding internal constructor(
    val view: ComposeView,
    val controller: LibraryComposeController
)

object LibraryComposeHost {
    const val ACTION_SETTINGS = "settings"
    const val ACTION_STORAGE = "storage"
    const val ACTION_ICON = "icon"
    const val ACTION_CLONE = "clone"
    const val ACTION_HOME = "home"
    const val ACTION_EXPORT = "export"
    const val ACTION_REMOVE = "remove"
    const val ACTION_FAVORITE = "favorite"
    const val ACTION_ENTER = "enter"
    const val ACTION_SAVES = "saves"
    const val ACTION_DOWNLOAD_VERSION = "download_version"

    @JvmStatic
    @JvmOverloads
    fun create(
        context: Context,
        initialGridView: Boolean,
        callbacks: LibraryCallbacks,
        sessionState: Bundle = Bundle()
    ): LibraryComposeBinding {
        val activity = context as? MainActivity
        applyAppFullscreen(activity)

        val items = mutableStateOf<List<LibraryItem>>(emptyList())
        val grid = mutableStateOf(initialGridView)
        val query = mutableStateOf(sessionState.getString("query").orEmpty())
        val selectedShortcutPath = mutableStateOf(
            sessionState.getString("selected_shortcut_path") ?: context.getSharedPreferences("library_compose_state", Context.MODE_PRIVATE)
                .getString("selected_shortcut_path", null)
        )
        val controller = LibraryComposeController(
            context.applicationContext,
            items,
            grid,
            query,
            selectedShortcutPath,
            sessionState
        )
        val view = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinZTheme {
                    LibraryRoot(
                        items.value,
                        grid.value,
                        query.value,
                        selectedShortcutPath,
                        callbacks,
                        sessionState,
                        controller::setSearchQuery
                    )
                }
            }
        }
        return LibraryComposeBinding(view, controller)
    }
}

internal enum class LibraryFilter { All, Favorites, Steam, Custom, Desktops, TestApps }

internal fun availableLibraryFilters(testAppsEnabled: Boolean): List<LibraryFilter> =
    LibraryFilter.entries.filter { it != LibraryFilter.TestApps || testAppsEnabled }

internal fun restoreLibraryFilter(name: String?, testAppsEnabled: Boolean): LibraryFilter =
    availableLibraryFilters(testAppsEnabled).firstOrNull { it.name == name } ?: LibraryFilter.All

internal fun filterLibraryItems(items: List<LibraryItem>, filter: LibraryFilter, query: String): List<LibraryItem> {
    val matching = items.filter { item ->
        if (item.testApp != (filter == LibraryFilter.TestApps)) return@filter false
        if (item.steamClient && filter != LibraryFilter.Steam) return@filter false
        val included = when (filter) {
            LibraryFilter.All -> true
            LibraryFilter.Favorites -> item.favorite
            LibraryFilter.Steam -> item.steam
            LibraryFilter.Custom -> item.manual && !item.steamClient
            // Desktops are environments, not games: their pane lists them.
            LibraryFilter.Desktops -> false
            LibraryFilter.TestApps -> item.testApp
        }
        included && (query.isBlank() || item.name.contains(query.trim(), ignoreCase = true))
    }
    if (filter == LibraryFilter.Steam) {
        // The client's own tile first, then what downloads, then the installed games (last played or installed first), then everything the account owns (by name).
        val downloads = matching.filter { it.downloadId.isNotEmpty() }
        val installed = matching.filter { !it.steamClient && !it.isPage }
            .sortedWith(compareByDescending<LibraryItem> { maxOf(it.lastRunAt, it.installedAt) }.thenBy { it.name.lowercase() })
        val owned = matching.filter { it.ownedAppId != 0L }.sortedBy { it.name.lowercase() }
        return matching.filter { it.steamClient } + downloads + installed + owned
    }
    return matching.filter { it.steamClient } + matching.filterNot { it.steamClient }
}

/** The tiles of the account's games for the Steam tab's Owned list: every game, and whether a version of it is installed (has a shortcut among [items]). */
internal fun ownedLibraryItems(games: List<com.skynetemu.app.steamlibrary.OwnedGame>, items: List<LibraryItem>): List<LibraryItem> {
    val installed = items.mapNotNull { it.steamAppId.takeIf { id -> id != 0L } }.toSet()
    return games.map {
        LibraryItem(
            id = "steam-owned:${it.appId}", shortcutPath = "steam-owned:${it.appId}", name = it.name, containerName = "", coverPath = null, bannerPath = null,
            iconPath = null, fallbackIcon = null, favorite = false, lastRunAt = 0, steam = true, ownedAppId = it.appId, ownedInstalled = it.appId in installed,
        )
    }
}

/**
 * The tiles of the Steam downloads that have no shortcut among [items] yet: waiting, running, paused, failed, being removed, or complete with the shortcut still to be made.
 * [problems] are copies that are complete but could not get one. The game's own tile takes the place of its download's as soon as it is there.
 */
internal fun downloadLibraryItems(
    entries: List<com.skynetemu.app.downloads.DownloadEntry>, items: List<LibraryItem>,
    problems: Collection<com.skynetemu.app.platform.SteamWindowsGames.ShortcutProblem> = emptyList(),
): List<LibraryItem> {
    val present = items.mapNotNull { it.steamKey }.toSet()
    fun tile(appId: Long, copyId: String, title: String, linux: Boolean?): LibraryItem {
        val id = com.skynetemu.app.steamlibrary.SteamDownloads.id(appId, copyId)
        return LibraryItem(
            id = "steam-download:$id", shortcutPath = "steam-download:$id", name = title, containerName = "", coverPath = null, bannerPath = null, iconPath = null, fallbackIcon = null,
            favorite = false, lastRunAt = 0, steam = true, isLinux = linux, steamAppId = appId, steamCopyId = copyId, downloadId = id,
        )
    }
    val downloads = entries.mapNotNull { entry ->
        val plan = (entry.task as? com.skynetemu.app.steamlibrary.SteamDownloadTask)?.plan ?: return@mapNotNull null
        // Valve's own runtime is not a game.
        if (plan.appId == com.skynetemu.app.steamlibrary.SteamLinuxTools.SCOUT_APP || entry.state === com.skynetemu.app.downloads.DownloadState.Cancelled) null
        else tile(plan.appId, plan.copyId, plan.title, plan.platform == "linux")
    }
    val without = problems.map { tile(it.appId, it.copyId, it.title, false) }.filter { p -> downloads.none { it.id == p.id } }
    return (downloads + without).filter { it.steamKey !in present }
}
