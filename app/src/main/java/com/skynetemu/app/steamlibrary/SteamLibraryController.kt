package com.skynetemu.app.steamlibrary

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.skynetemu.app.steamaccount.SteamAccounts
import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo
import com.winlator.cmod.linux.SteamPaths
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** One owned game as the list shows it. */
class OwnedGame(val info: SteamAppInfo, val platforms: List<String>, val installed: Boolean) {
    val appId: Long get() = info.appId
    val name: String get() = info.name
}

sealed interface LibraryListState {
    class Loading(val message: String) : LibraryListState
    class Ready(val games: List<OwnedGame>) : LibraryListState
    class Failed(val message: String) : LibraryListState
}

sealed interface InstallState {
    object Idle : InstallState
    class Running(val message: String, val done: Long, val total: Long) : InstallState
    class Done(val folder: File) : InstallState
    class Failed(val message: String) : InstallState
}

/**
 * The state behind the Steam library screen: one session with Steam while the screen is open, the owned games read from it, and the install of one game.
 * Callbacks arrive on the main thread. Work runs on one background thread; Steam is asked only when the screen opens.
 */
class SteamLibraryController(private val context: Context, private val library: File = File(SteamPaths.GAMES_ROOT, "SteamLibrary")) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-library").apply { isDaemon = true } }
    private var session: SteamLibrarySession? = null
    private var owned: Set<Long> = emptySet()
    @Volatile private var closed = false
    private var handle: DepotEngine.Handle? = null

    var onList: (LibraryListState) -> Unit = {}
    var onInstall: (InstallState) -> Unit = {}

    fun libraryFolder(): File = library

    fun freeBytes(): Long {
        var check: File? = library
        while (check != null && !check.exists()) check = check.parentFile
        return check?.usableSpace ?: 0
    }

    fun load() {
        post { onList(LibraryListState.Loading("Signing in to Steam…")) }
        worker.execute {
            try {
                val account = SteamAccounts.account(context) ?: throw IOException("You are not signed in to Steam.")
                val s = session ?: SteamLibrarySession.open(account.accountName, account.refreshToken).also { session = it }
                post { onList(LibraryListState.Loading("Reading your library…")) }
                owned = s.ownedAppIds()
                val games = ArrayList<OwnedGame>()
                val ids = owned.toList()
                for (i in ids.indices step 40) {
                    if (closed) return@execute
                    post { onList(LibraryListState.Loading("Reading your library… ${minOf(i + 40, ids.size)} of ${ids.size}")) }
                    for (info in s.appInfos(ids.subList(i, minOf(ids.size, i + 40))).values) {
                        if (!info.type.equals("Game", ignoreCase = true) || info.name.isEmpty()) continue
                        val platforms = SteamInstallPlanner.platforms(info)
                        if (platforms.isEmpty()) continue
                        games.add(OwnedGame(info, platforms, File(library, "steamapps/appmanifest_${info.appId}.acf").exists()))
                    }
                }
                games.sortBy { it.name.lowercase() }
                post { onList(LibraryListState.Ready(games)) }
            } catch (e: IOException) {
                Log.w(TAG, "Library not loaded", e)
                post { onList(LibraryListState.Failed(e.message ?: "The library could not be read.")) }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Library not loaded", e)
                post { onList(LibraryListState.Failed("The library could not be read.")) }
            }
        }
    }

    fun plan(game: OwnedGame, platform: String, branch: String): SteamPlanResult =
        SteamInstallPlanner.plan(game.info, platform, branch, "english", owned, library)

    fun branches(game: OwnedGame, platform: String): List<String> {
        val names = DepotSelection.branches(game.info, platform).map { it.name }
        return if ("public" in names) listOf("public") + names.filter { it != "public" } else names
    }

    fun install(plan: SteamInstallPlan) {
        val s = session
        val account = SteamAccounts.account(context)
        if (s == null || account == null) {
            post { onInstall(InstallState.Failed("You are not signed in to Steam.")) }
            return
        }
        SteamInstallPlanner.spaceProblem(plan)?.let { problem ->
            post { onInstall(InstallState.Failed(problem)) }
            return
        }
        post { onInstall(InstallState.Running("Starting…", 0, plan.installBytes)) }
        handle = SteamInstaller(s, account.steamId).install(plan, object : SteamInstaller.Listener {
            override fun onMessage(message: String) = post { onInstall(InstallState.Running(message, last.first, last.second)) }
            override fun onBytes(done: Long, total: Long) { last = done to total; post { onInstall(InstallState.Running("Downloading…", done, total)) } }
            override fun onFinished(ok: Boolean, error: String?) {
                handle = null
                post { onInstall(if (ok) InstallState.Done(plan.folder) else InstallState.Failed(error ?: "The download did not finish.")) }
            }
            private var last = 0L to plan.installBytes
        })
    }

    fun cancelInstall() {
        handle?.cancel()
    }

    private fun post(block: () -> Unit) {
        if (!closed) main.post { if (!closed) block() }
    }

    override fun close() {
        closed = true
        handle?.cancel()
        worker.execute { session?.close(); session = null }
        worker.shutdown()
    }

    companion object {
        private const val TAG = "SteamLibrary"
    }
}
