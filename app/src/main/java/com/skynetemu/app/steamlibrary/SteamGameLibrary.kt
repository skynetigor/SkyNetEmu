package com.skynetemu.app.steamlibrary

import android.content.Context
import com.skynetemu.app.platform.SteamWindowsGames
import com.skynetemu.app.steamhost.SteamAppClientLaunch
import com.skynetemu.app.steamhost.SteamLinuxLaunch
import com.winlator.cmod.container.ContainerManager
import com.skynetemu.app.session.DesktopFileReader
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.core.WindowsExecutable
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.gameprofile.GameVersionMatcher
import com.winlator.cmod.linux.SteamAppInfo
import com.winlator.cmod.linux.SteamPaths
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Steam games on this device, as the library and a game's page show them ([SteamGame]): read from the install records, the shortcuts and the remembered choices. What takes
 * longer (which platforms the files run on, what the version is called) is found out once in the background and remembered.
 */
object SteamGameLibrary {
    private val mutableGames = MutableStateFlow<Map<Long, SteamGame>>(emptyMap())
    /** As of the last [load]. */
    @JvmStatic
    val games: StateFlow<Map<Long, SteamGame>> get() = mutableGames

    private val names = ConcurrentHashMap<String, String>()
    private var store: SteamGameRecords? = null

    @Synchronized
    fun records(context: Context): SteamGameRecords = store ?: SteamGameRecords(File(context.applicationContext.filesDir, "steam-games.json")).also { store = it }

    /** Puts the games together from [shortcuts] (all of them). Reads the small install records only, so the library can call it when it draws. */
    @JvmStatic
    @Synchronized
    fun load(context: Context, shortcuts: List<Shortcut>): Map<Long, SteamGame> {
        val records = records(context)
        val installed = SteamUninstaller.all(SteamPaths.APP_LIBRARY).groupBy { it.appId }
        val setups = HashMap<Long, MutableList<SteamSetup>>()
        val shortcutNames = HashMap<Long, String>()
        for (shortcut in shortcuts) {
            val setup = setupOf(context, shortcut, installed.values.flatten(), records) ?: continue
            setups.getOrPut(setup.appId) { ArrayList() }.add(setup)
            shortcutNames.putIfAbsent(setup.appId, shortcut.name)
        }
        val problems = SteamWindowsGames.problems.value.mapValues { it.value.reason }
        val result = LinkedHashMap<Long, SteamGame>()
        for (appId in installed.keys + setups.keys) {
            val files = installed[appId].orEmpty()
            val name = files.firstOrNull()?.name ?: SteamTab.owned(context, appId.toString())?.name ?: shortcutNames[appId] ?: "Steam game $appId"
            val game = SteamGames.build(appId, name, files, setups[appId].orEmpty(), records.get(appId), names, problems) ?: continue
            records.update(appId) { SteamGames.settled(game, it) }
            result[appId] = game
        }
        mutableGames.value = result
        return result
    }

    /** As [load], reading the shortcuts too: off the main thread. */
    @JvmStatic
    fun reload(context: Context): Map<Long, SteamGame> = load(context, ContainerManager(context).loadShortcuts().filterNotNull().filter { it.file != null })

    /** The Steam game, version and platform a shortcut runs, or null when it is none of a Steam game. */
    private fun setupOf(context: Context, shortcut: Shortcut, installed: List<InstalledSteamGame>, records: SteamGameRecords): SteamSetup? {
        val appId = SteamGameShortcuts.appId(shortcut)
        val platform = when {
            shortcut.container.isLinux -> SteamPlatforms.LINUX
            shortcut.getExtra(WindowsExecutable.SHORTCUT_ARCHITECTURE_KEY) == WindowsExecutable.Architecture.ARM64.id -> SteamPlatforms.WINDOWS_ARM64
            else -> SteamPlatforms.WINDOWS
        }
        fun setup(appId: Long, copyId: String, own: Boolean) = SteamSetup(appId, copyId, platform, shortcut.file.path, shortcut.container.name,
            shortcut.getExtra("lastRunAt", "0").toLongOrNull() ?: 0, shortcut.getExtra("favorite", "0") == "1", own)
        if (appId != 0L) return setup(appId, SteamCopies.of(shortcut), false)
        // A shortcut the person made ("Add game") for a Steam game's own program is a platform of that game, not one more game.
        val program = programOf(context, shortcut) ?: return null
        val game = installed.firstOrNull { program.startsWith(it.folder.path + "/", ignoreCase = true) } ?: return null
        val path = program.substring(game.folder.path.length + 1)
        val known = records.get(game.appId).programs[SteamGames.filesKey(game.manifests)].orEmpty()
        return if (known.any { it.platform == platform && it.path.equals(path, ignoreCase = true) }) setup(game.appId, game.copyId, true) else null
    }

    /** The program file a shortcut starts, on shared storage and named as [SteamPaths.APP_LIBRARY] names it; null for anything else. */
    private fun programOf(context: Context, shortcut: Shortcut): String? {
        val path = shortcut.path ?: return null
        if (!path.contains(SteamPaths.APP_LIBRARY.name)) return null
        val host = if (shortcut.container.isLinux) path else GameFolder.unixExePath(ImageFs.find(context), shortcut.container, path) ?: return null
        val storage = android.os.Environment.getExternalStorageDirectory().path
        return if (host.startsWith("/sdcard/")) storage + host.removePrefix("/sdcard") else host
    }

    /** The Steam game a shortcut belongs to (as of the last [load]), or 0. */
    @JvmStatic
    fun gameOf(shortcut: Shortcut): Long {
        val path = shortcut.file?.path ?: return 0
        return mutableGames.value.values.firstOrNull { g -> g.versions.any { v -> v.ways.any { it.setup?.path == path } } }?.appId ?: SteamGameShortcuts.appId(shortcut)
    }

    /** What the person knows a shortcut as: a Steam game's name, whatever version and platform it runs. The play time is counted under it. */
    @JvmStatic
    fun displayName(shortcut: Shortcut): String = mutableGames.value[gameOf(shortcut)]?.name ?: shortcut.name

    /** [shortcuts] with one for each Steam game: the one that starts its default. For lists of games that are made of shortcuts. */
    @JvmStatic
    fun onePerGame(shortcuts: List<Shortcut>): List<Shortcut> = shortcuts.filter { s ->
        val game = mutableGames.value[gameOf(s)] ?: return@filter true
        s.file?.path == game.default.defaultWay.setup?.path
    }

    /** Every shortcut that runs these files; they go when the files are deleted. Reads all shortcuts: off the main thread. */
    fun shortcutsOf(context: Context, game: InstalledSteamGame): List<Shortcut> =
        ContainerManager(context).loadShortcuts().filterNotNull().filter { s ->
            s.file != null && ((SteamGameShortcuts.appId(s) == game.appId && SteamCopies.of(s) == game.copyId) || programOf(context, s)?.startsWith(game.folder.path + "/", ignoreCase = true) == true)
        }

    /** The shortcut with this path as it is on the storage now, or null when it is gone. */
    @JvmStatic
    fun shortcut(context: Context, path: String): Shortcut? {
        val file = File(path)
        val container = if (file.isFile) ContainerManager(context).getContainerById(DesktopFileReader.containerId(file)) else null
        return container?.let { Shortcut(it, file) }
    }

    // ---- what is found out once ----

    /** Steam's start options of a game: kept, so an install knows its platforms without asking again. True when they are new. */
    fun learn(context: Context, info: SteamAppInfo): Boolean {
        val starts = SteamStart.of(info)
        val own = SteamPlatforms.ownDepots(info)
        var changed = false
        records(context).update(info.appId) { record ->
            // What was found without them, or with others, is looked for again.
            if (record.starts == starts && record.ownDepots == own) record else { changed = true; record.copy(starts = starts, ownDepots = own, programs = emptyMap()) }
        }
        return changed
    }

    /** The Linux program Steam starts in a game the app installed, relative to the game's folder; null when Steam does not name one that is there. */
    @JvmStatic
    fun linuxProgram(context: Context, appId: Long, copyId: String): String? {
        val game = SteamUninstaller.find(SteamPaths.APP_LIBRARY, appId, copyId) ?: return null
        val record = records(context).get(appId)
        val found = record.programs[SteamGames.filesKey(game.manifests)] ?: SteamPlatforms.ofInstalled(game, record.starts.orEmpty(), record.ownDepots, emptyList(), emptyList())
        return found.firstOrNull { it.platform == SteamPlatforms.LINUX }?.path?.takeIf { it.isNotEmpty() && File(game.folder, it).isFile }
    }

    /** Finds the platforms and the names of the installed versions that are not known yet. Reads the games' folders: off the main thread. True when something is new. */
    @JvmStatic
    @JvmOverloads
    fun findOut(context: Context, only: Long = 0): Boolean {
        val records = records(context)
        var changed = false
        for (game in SteamUninstaller.all(SteamPaths.APP_LIBRARY)) {
            if (only != 0L && game.appId != only) continue
            val key = SteamGames.filesKey(game.manifests)
            val record = records.get(game.appId)
            val profile = SteamVersions.profile(context, game.appId)
            if (record.programs[key] == null) {
                val found = SteamPlatforms.ofInstalled(game, record.starts.orEmpty(), record.ownDepots, profile?.executables(GameProfile.Platform.WINDOWS).orEmpty(), profile?.executables(GameProfile.Platform.LINUX).orEmpty())
                records.update(game.appId) { it.copy(programs = it.programs + (key to found)) }
                changed = true
            }
            val name = profile?.let { GameVersionMatcher.installedLabel(it, game.folder, if (game.buildId > 0) game.buildId else -1) }.orEmpty()
                // "0.41.0.0" is the game's own way to write 0.41.0.
                .replace(Regex("^([0-9]+\\.[0-9]+\\.[0-9]+)\\.0$"), "$1")
            if (names.put(key, name).orEmpty() != name) changed = true
        }
        return changed
    }

    // ---- choices ----

    /** Makes this version the one Play starts, on this platform. */
    fun makeDefault(context: Context, appId: Long, version: String, way: String) = change(context, appId) { it.copy(version = version, platforms = it.platforms + (version to way)) }

    @JvmStatic
    fun setFavourite(context: Context, appId: Long, favourite: Boolean) = change(context, appId) { it.copy(favourite = favourite) }

    @Synchronized
    private fun change(context: Context, appId: Long, change: (SteamGameRecord) -> SteamGameRecord) {
        val record = records(context).update(appId, change)
        val game = mutableGames.value[appId] ?: return
        val setups = game.versions.flatMap { v -> v.ways.mapNotNull { it.setup } }
        val problems = SteamWindowsGames.problems.value.mapValues { it.value.reason }
        SteamGames.build(appId, game.name, game.versions.flatMap { it.files }, setups, record, names, problems)?.let { mutableGames.value = mutableGames.value + (appId to it) }
    }

    /**
     * An installed copy became another build ([old] to [now]): what is remembered under the old one goes over, and shortcuts that name a program which has another place now
     * follow it. Reads the storage: off the main thread.
     */
    fun moved(context: Context, old: InstalledSteamGame, now: InstalledSteamGame) {
        val from = SteamGames.versionKey(old)
        val to = SteamGames.versionKey(now)
        val shared = SteamUninstaller.copies(SteamPaths.APP_LIBRARY, now.appId).any { SteamGames.versionKey(it) == from }
        val oldPrograms = records(context).get(now.appId).programs[SteamGames.filesKey(old.manifests)].orEmpty()
        records(context).update(now.appId) { SteamGames.moved(it, from, to, SteamGames.filesKey(old.manifests), keepOld = shared) }
        findOut(context, now.appId)
        val programs = records(context).get(now.appId).programs[SteamGames.filesKey(now.manifests)].orEmpty()
        for (was in oldPrograms) {
            val program = programs.firstOrNull { it.platform == was.platform }?.path.orEmpty()
            if (was.path.isEmpty() || program.isEmpty() || program == was.path || File(now.folder, was.path).isFile) continue
            for (shortcut in shortcutsOf(context, now)) {
                val text = shortcut.file.readText()
                val moved = text.replace(File(now.folder, was.path).path, File(now.folder, program).path)
                if (moved != text) shortcut.file.writeText(moved)
            }
        }
        reload(context)
        SteamWindowsGames.onShortcutsMade?.let { android.os.Handler(android.os.Looper.getMainLooper()).post(it) }
    }

    // ---- what a start needs ----

    /** The game's own setting in the registry for this platform. */
    fun settings(profile: GameProfile?, game: InstalledSteamGame, platform: String): GameProfile.Settings? {
        if (profile == null) return null
        val version = GameVersionMatcher.detect(profile, game.folder, if (game.buildId > 0) game.buildId else -1)?.version
        return profile.effective(version, if (platform == SteamPlatforms.LINUX) GameProfile.Platform.LINUX else GameProfile.Platform.WINDOWS)
    }

    /** Whether starting it needs the Steam sign-in; some games start without Steam by their registry profile. */
    fun needsSignIn(context: Context, way: SteamWay): Boolean {
        val shortcut = way.setup?.let { shortcut(context, it.path) }
        if (shortcut == null) {
            val files = way.files ?: return true
            return settings(SteamVersions.profile(context, files.appId), files, way.platform)?.noSteam?.enabled != true
        }
        if (!shortcut.container.isLinux) return SteamAppClientLaunch.enabled(shortcut)
        return SteamLinuxLaunch.enabled(shortcut) && GameProfiles.resolve(context, shortcut.container, shortcut)?.runsWithoutSteam() != true
    }

    /** Whether [way] can be started right now; if not, the game's page says what is in the way. Reads files. */
    @JvmStatic
    fun canStart(context: Context, way: SteamWay): Boolean =
        way.setup != null && way.problem == null && (com.skynetemu.app.steamaccount.SteamAccounts.account(context) != null || !needsSignIn(context, way))

    /** A sentence for a platform that nobody is known to have played this game on, or null. */
    fun note(context: Context, way: SteamWay): String? {
        if ((way.setup?.lastRunAt ?: 0) > 0) return null
        val files = way.files ?: return null
        val profile = SteamVersions.profile(context, files.appId)
        if (way.platform == SteamPlatforms.LINUX) return SteamPlatformChoice.note("linux", emptyList(), SteamPlatformChoice.linuxHasSetup(profile))
        val tested = profile?.let { GameVersionMatcher.detect(it, files.folder, if (files.buildId > 0) files.buildId else -1)?.version }?.preferredPlatform
        return if (tested == GameProfile.Platform.LINUX) "Linux is the tested platform for this game. ${way.label} may not start." else null
    }
}
