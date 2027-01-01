package com.skynetemu.app.steamlibrary

import android.content.Context
import android.util.Log
import com.skynetemu.app.steam.SteamErrors
import com.skynetemu.app.steamaccount.SteamAccounts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** What the Steam tab of the Library shows. */
sealed interface SteamTabState {
    /** No account: the sign-in form. */
    object SignedOut : SteamTabState

    /** Steam refused the stored sign-in: the sign-in form with "Sign in again". */
    object SessionEnded : SteamTabState

    /** First run after the sign-in: the two runtimes are downloaded. [error] set: it stopped, with Retry. */
    class Setup(val message: String, val fraction: Float?, val error: String? = null) : SteamTabState

    /** No cached list yet: the library is being read from Steam. */
    class Loading(val message: String, val fraction: Float?) : SteamTabState

    class Ready(val games: List<OwnedGame>, val refreshing: Boolean, val note: String?) : SteamTabState

    class Failed(val message: String) : SteamTabState
}

/**
 * The state behind the Steam tab: signed out, setting up (the runtimes), reading the library, or the list. The list comes from the cache at once and is read again from
 * Steam when the person enters the tab (not more than every few minutes); a failed read keeps the cached list with a quiet note. Callers use [enter] and watch [state].
 */
object SteamTab {
    private const val TAG = "SteamTab"
    private const val FRESH_MILLIS = 5L * 60 * 1000

    val state: StateFlow<SteamTabState> get() = mutableState
    private val mutableState = MutableStateFlow<SteamTabState>(SteamTabState.SignedOut)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-tab").apply { isDaemon = true } }
    @Volatile private var busy = false

    /** The game with this app id in the list the tab shows, or null. */
    @JvmStatic
    fun owned(appId: String): OwnedGame? = (mutableState.value as? SteamTabState.Ready)?.games?.firstOrNull { it.appId.toString() == appId }

    /** The same, also from the cached list when the tab has not been opened yet in this run (a notification can open a game's page first). */
    @JvmStatic
    fun owned(context: Context, appId: String): OwnedGame? {
        owned(appId)?.let { return it }
        val account = SteamAccounts.account(context) ?: return null
        return cache(context).load(account.steamId)?.games?.firstOrNull { it.appId.toString() == appId }
    }

    private fun cache(context: Context) = SteamOwnedCache(File(context.applicationContext.noBackupFilesDir, "steam-library/owned.json"))

    /** The person is on the Steam tab: find the state and, when needed, set up and refresh. Safe to call often. */
    @JvmStatic
    @JvmOverloads
    fun enter(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        if (busy) return
        busy = true
        worker.execute {
            try {
                run(app, force)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Steam tab failed", e)
                SteamErrors.report(SteamErrors.LIBRARY, e)
                if (mutableState.value !is SteamTabState.Ready) mutableState.value = SteamTabState.Failed("The Steam library could not be opened.")
            } finally {
                busy = false
            }
        }
    }

    /** Steam refused the stored sign-in (a refresh, a page or a download found out): the tab asks for a new one. */
    @JvmStatic
    fun markSessionEnded() {
        mutableState.value = SteamTabState.SessionEnded
    }

    /** The account is gone (sign-out): nothing of its library stays. */
    @JvmStatic
    fun signedOut(context: Context) {
        cache(context).clear()
        mutableState.value = SteamTabState.SignedOut
    }

    private fun run(context: Context, force: Boolean) {
        val account = SteamAccounts.account(context)
        if (account == null) {
            cache(context).clear()
            mutableState.value = SteamTabState.SignedOut
            return
        }
        // Also here: at the app's first start it had no storage permission yet.
        SteamDownloads.restore()
        SteamUpdates.load(context)
        if (!setUp(context)) return
        // The Linux runtime of a Linux game the app installed: downloaded (or its links restored) in the background.
        Thread({ SteamLinuxTools.ensureForInstalledGames(context); SteamCloudProbe.runIfRequested(context) }, "steam-linux-tools").start()
        val cache = cache(context)
        val cached = cache.load(account.steamId)
        if (cached != null) {
            val fresh = System.currentTimeMillis() - cached.updatedMillis < FRESH_MILLIS
            mutableState.value = SteamTabState.Ready(cached.games, !fresh || force, null)
            if (fresh && !force) return
        } else {
            mutableState.value = SteamTabState.Loading("Signing in to Steam…", null)
        }
        try {
            val fetched = fetch(context, cached == null)
            cache.save(OwnedSnapshot(account.steamId, System.currentTimeMillis(), fetched.first, fetched.second))
            mutableState.value = SteamTabState.Ready(fetched.second, false, null)
        } catch (e: SessionEndedException) {
            mutableState.value = SteamTabState.SessionEnded
        } catch (e: IOException) {
            Log.w(TAG, "Library not read", e)
            SteamErrors.report(SteamErrors.LIBRARY, e)
            mutableState.value = if (cached != null) SteamTabState.Ready(cached.games, false, "Offline, showing the last list.")
            else SteamTabState.Failed(e.message ?: "The library could not be read.")
        }
    }

    /** Both runtimes installed (downloading what is missing, with progress); false when it stopped (the state says why). */
    private fun setUp(context: Context): Boolean {
        val windows = SteamAccounts.runtime(context)
        val linux = SteamAccounts.linuxRuntime(context)
        if (windows.isInstalled() && linux.isInstalled()) return true
        try {
            if (!windows.isInstalled()) {
                mutableState.value = SteamTabState.Setup("Setting up Steam for Windows games…", 0f)
                windows.install { fraction, phase -> mutableState.value = SteamTabState.Setup("Setting up Steam for Windows games: $phase…", fraction) }
            }
            if (!linux.isInstalled()) {
                mutableState.value = SteamTabState.Setup("Setting up Steam for Linux games…", 0f)
                linux.install { fraction, phase -> mutableState.value = SteamTabState.Setup("Setting up Steam for Linux games: $phase…", fraction) }
            }
            return true
        } catch (e: IOException) {
            SteamErrors.report(SteamErrors.RUNTIME, e)
            mutableState.value = SteamTabState.Setup("Steam could not be set up.", null, e.message ?: "The download did not work.")
            return false
        }
    }

    @Throws(IOException::class)
    private fun fetch(context: Context, showProgress: Boolean): Pair<Set<Long>, List<OwnedGame>> {
        val session = SteamLibraryHub.acquire(context)
        try {
            if (showProgress) mutableState.value = SteamTabState.Loading("Reading your library…", null)
            val owned = session.ownedAppIds()
            val ids = owned.toList()
            val games = ArrayList<OwnedGame>()
            val installed = SteamUninstaller.all(com.winlator.cmod.linux.SteamPaths.APP_LIBRARY).map { it.appId }.toSet()
            val ofInstalled = ArrayList<com.winlator.cmod.linux.SteamAppInfo>()
            for (i in ids.indices step 40) {
                val end = minOf(ids.size, i + 40)
                if (showProgress) mutableState.value = SteamTabState.Loading("Loading your library… $end of ${ids.size}", end.toFloat() / ids.size)
                for (info in session.appInfos(ids.subList(i, end)).values) {
                    if (info.appId in installed) ofInstalled.add(info)
                    if (!info.type.equals("Game", ignoreCase = true) || info.name.isEmpty()) continue
                    val platforms = SteamInstallPlanner.platforms(info)
                    if (platforms.isEmpty()) continue
                    games.add(OwnedGame(info.appId, info.name, platforms))
                }
            }
            SteamUpdates.check(context, ofInstalled, owned)
            games.sortBy { it.name.lowercase() }
            return owned to games
        } finally {
            SteamLibraryHub.release()
        }
    }
}
