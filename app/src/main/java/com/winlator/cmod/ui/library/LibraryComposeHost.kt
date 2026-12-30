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
    /** A game of the Steam account that is not on the device, in the Steam tab's "Not installed" list. 0 for everything else. */
    val ownedAppId: Long = 0,
    /** A Steam game the app installed: the menu's last action deletes its files ("Delete game files") instead of removing a shortcut. */
    val deletable: Boolean = false,
    /** A Steam download, by its id in the download center: its state is shown on the tile (only in the Steam tab). Empty for everything else. */
    val downloadId: String = "",
    /** When the app installed the Steam game (milliseconds), 0 when it did not: a new game is not last in the list only because it was never started. */
    val installedAt: Long = 0,
    /** The one tile of a Steam game that is on the device, whatever number of versions and platforms it has; its [shortcutPath] is then [steamGamePath]. 0 for everything else. */
    val steamGameId: Long = 0,
    /** For a Steam game: the shortcut that Play starts (the default version on its default platform), empty while there is none. */
    val runs: String = "",
    /** For a Steam game: what Play starts, in words ("0.41.0 on Linux"). */
    val runsLabel: String = "",
    val versionCount: Int = 0,
    /** A Steam game with several versions or platforms: what a menu would do to "the game" is not clear then. */
    val hasChoice: Boolean = false,
    /** A Steam game whose default cannot start. */
    val problem: Boolean = false
) {
    /** It is not on the device (yet): a game of the "Not installed" list, or one whose first version downloads. */
    val isPage: Boolean get() = ownedAppId != 0L || (downloadId.isNotEmpty() && steamGameId == 0L)

    /** A tap opens a page instead of starting something. */
    val opensPage: Boolean get() = isPage || steamGameId != 0L

    /** The shortcut that the badges and the environment line describe. */
    val describes: String get() = if (steamGameId != 0L) runs else shortcutPath

    companion object {
        /** What names a Steam game's tile, before, while and after it is installed: the selection stays on it. */
        @JvmStatic
        fun steamGamePath(appId: Long) = "steam-game:$appId"

        /** The app id in such a name (also in that of the "Not installed" list), or 0. */
        @JvmStatic
        fun steamGameOf(path: String): Long = if (path.startsWith("steam-game:")) path.removePrefix("steam-game:").toLongOrNull() ?: 0 else 0
    }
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
        // The client's own tile first, then what downloads, then the installed games (last played or installed first), then the rest of the account's games (by name).
        val here = matching.filter { !it.steamClient && it.ownedAppId == 0L }
        val (downloading, installed) = here.partition { it.downloadId.isNotEmpty() }
        val recent = compareByDescending<LibraryItem> { maxOf(it.lastRunAt, it.installedAt) }.thenBy { it.name.lowercase() }
        val owned = matching.filter { it.ownedAppId != 0L }.sortedBy { it.name.lowercase() }
        return matching.filter { it.steamClient } + downloading.sortedWith(compareBy<LibraryItem> { !it.isPage }.then(recent)) + installed.sortedWith(recent) + owned
    }
    return matching.filter { it.steamClient } + matching.filterNot { it.steamClient }
}

/** The tile of a Steam game on the device. [bases] are the tiles its shortcuts would have, by shortcut path: art and badges come from the one Play starts. */
internal fun steamGameItem(game: com.skynetemu.app.steamlibrary.SteamGame, bases: Map<String, LibraryItem>): LibraryItem {
    val way = game.default.defaultWay
    val base = way.setup?.let { bases[it.path] }
    // Art the person chose for another version is still the game's.
    val chosenArt = (listOfNotNull(base) + bases.values).firstNotNullOfOrNull { b -> b.iconPath?.takeIf { it.endsWith(".user.png", ignoreCase = true) } }
    val path = LibraryItem.steamGamePath(game.appId)
    return LibraryItem(
        id = path, shortcutPath = path, name = game.name, containerName = base?.containerName.orEmpty(), coverPath = base?.coverPath, bannerPath = base?.bannerPath,
        iconPath = chosenArt ?: base?.iconPath, fallbackIcon = base?.fallbackIcon, favorite = game.favourite, lastRunAt = game.lastRunAt, steam = true,
        isLinux = way.platform == com.skynetemu.app.steamlibrary.SteamPlatforms.LINUX, steamAppId = game.appId, deletable = game.default.files.isNotEmpty(), installedAt = game.installedAt,
        steamGameId = game.appId, runs = way.setup?.path.orEmpty(), runsLabel = "${game.default.label} on ${way.label}", versionCount = game.versions.size,
        hasChoice = game.versions.size > 1 || game.default.ways.size > 1, problem = way.problem != null,
    )
}

/** What the library shows for the shortcuts of the device: a tile for each Steam game, and every shortcut that is none of a Steam game as it is. */
internal object SteamTiles {
    @JvmStatic
    fun grouped(items: List<LibraryItem>, games: Collection<com.skynetemu.app.steamlibrary.SteamGame>): List<LibraryItem> {
        val byPath = items.associateBy { it.shortcutPath }
        val paths = games.associateWith { g -> g.versions.flatMap { v -> v.ways.mapNotNull { it.setup?.path } } }
        // Also what no platform shows (a second setup of files that another copy serves): it is not one more game.
        val steam = games.map { it.appId }.toSet()
        val taken = paths.values.flatten().toSet()
        val rest = items.filter { it.shortcutPath !in taken && it.steamAppId !in steam }
        return (rest + games.map { g -> steamGameItem(g, paths.getValue(g).mapNotNull { p -> byPath[p]?.let { p to it } }.toMap()) }).sortedBy { it.name.lowercase() }
    }
}

/** The tiles of the account's games that are not [present] (installed or on their way): the Steam tab's "Not installed" list. */
internal fun ownedLibraryItems(games: List<com.skynetemu.app.steamlibrary.OwnedGame>, present: Set<Long>): List<LibraryItem> = games.filter { it.appId !in present }.map {
    LibraryItem(
        id = "steam-owned:${it.appId}", shortcutPath = "steam-owned:${it.appId}", name = it.name, containerName = "", coverPath = null, bannerPath = null,
        iconPath = null, fallbackIcon = null, favorite = false, lastRunAt = 0, steam = true, ownedAppId = it.appId,
    )
}

/** Which of a game's downloads its tile shows. */
private fun rank(state: com.skynetemu.app.downloads.DownloadState): Int = when (state) {
    is com.skynetemu.app.downloads.DownloadState.Running, com.skynetemu.app.downloads.DownloadState.Removing -> 0
    is com.skynetemu.app.downloads.DownloadState.Failed -> 1
    com.skynetemu.app.downloads.DownloadState.Queued -> 2
    is com.skynetemu.app.downloads.DownloadState.Paused -> 3
    else -> 4
}

/**
 * [items] with the Steam downloads on their games' tiles; a game whose first version downloads gets a tile that becomes the installed game's. A complete download is shown
 * only until the game is among the items.
 */
internal fun withDownloads(items: List<LibraryItem>, entries: List<com.skynetemu.app.downloads.DownloadEntry>): List<LibraryItem> {
    val shown = LinkedHashMap<Long, com.skynetemu.app.downloads.DownloadEntry>()
    for (entry in entries) {
        val plan = (entry.task as? com.skynetemu.app.steamlibrary.SteamDownloadTask)?.plan ?: continue
        // Valve's own runtime is not a game.
        if (plan.appId == com.skynetemu.app.steamlibrary.SteamLinuxTools.SCOUT_APP || entry.state === com.skynetemu.app.downloads.DownloadState.Cancelled) continue
        val before = shown[plan.appId]
        if (before == null || rank(entry.state) < rank(before.state)) shown[plan.appId] = entry
    }
    val present = items.filter { it.steamGameId != 0L }.map { it.steamGameId }.toSet()
    val onTiles = items.map { item -> shown[item.steamGameId]?.takeIf { it.state !is com.skynetemu.app.downloads.DownloadState.Done }?.let { item.copy(downloadId = it.id) } ?: item }
    val first = shown.filterKeys { it !in present }.map { (appId, entry) ->
        val plan = (entry.task as com.skynetemu.app.steamlibrary.SteamDownloadTask).plan
        val path = LibraryItem.steamGamePath(appId)
        LibraryItem(
            id = path, shortcutPath = path, name = plan.name, containerName = "", coverPath = null, bannerPath = null, iconPath = null, fallbackIcon = null,
            favorite = false, lastRunAt = 0, steam = true, isLinux = plan.platform == "linux", steamAppId = appId, downloadId = entry.id,
        )
    }
    return onTiles + first
}
