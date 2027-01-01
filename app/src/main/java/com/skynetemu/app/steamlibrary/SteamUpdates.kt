package com.skynetemu.app.steamlibrary

import android.content.Context
import android.util.Log
import com.skynetemu.app.session.OpenSession
import com.skynetemu.app.steam.SteamErrors
import com.skynetemu.app.steamaccount.SteamAccounts
import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo
import com.winlator.cmod.linux.SteamPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** When an installed copy can be updated, and to what. No Android and no storage in it. */
object SteamUpdateRules {
    const val BRANCH = "public"

    /** Installed as the latest public version. A beta or an older build was chosen on purpose. */
    fun follows(game: InstalledSteamGame): Boolean = game.branch == BRANCH && game.versionLabel.isEmpty() && game.manifests.isNotEmpty()

    /**
     * The update of [game], or null when it is up to date. [owned] decides which DLC belong to it; [others] are the other installed copies of the game: when one of them is the new
     * build, the old one was kept on purpose.
     */
    fun plan(info: SteamAppInfo, game: InstalledSteamGame, owned: Set<Long>, others: List<InstalledSteamGame>, library: File, language: String = "english"): SteamInstallPlan? {
        if (!follows(game)) return null
        val buildId = info.branches[BRANCH]?.buildId ?: 0
        val picks = DepotSelection.select(info, game.platform, language, BRANCH, null, owned)
        if (buildId == 0L || picks.isEmpty()) return null
        val files = picks.associate { it.depot to it.manifest }
        if (files == game.manifests || others.any { it.manifests == files }) return null
        // The same build can only have got more: a DLC that was bought.
        if (buildId == game.buildId && game.manifests.keys.containsAll(files.keys)) return null
        return SteamInstallPlan(
            game.appId, info.name.ifEmpty { game.name }, game.installDir, buildId, game.platform, BRANCH, language, picks, library, game.copyId,
            game.title.replace("(build ${game.buildId})", "(build $buildId)"), update = SteamUpdateBase(game.buildId, game.manifests),
        )
    }
}

/** The updates that are known for the installed Steam games, and putting a downloaded one in place. */
object SteamUpdates {
    private const val TAG = "SteamUpdates"
    private const val PREFS = "steam_updates"
    private const val KEY_LOOKED = "looked"
    private const val EVERY_MILLIS = 6L * 3600 * 1000
    private val library: File get() = SteamPaths.APP_LIBRARY

    private val mutableAvailable = MutableStateFlow<Map<String, SteamInstallPlan>>(emptyMap())
    /** By [SteamCopies.key]. Read it with [of]: a game can have changed since. */
    @JvmStatic val available: StateFlow<Map<String, SteamInstallPlan>> get() = mutableAvailable

    private val mutableWaiting = MutableStateFlow<Set<String>>(emptySet())
    /** Updates that are downloaded and wait for the running game to be closed. */
    val waiting: StateFlow<Set<String>> get() = mutableWaiting

    @Volatile private var looking = false
    private var loaded = false
    /** Held while an update is put in place. */
    private val swapping = Any()

    // ---- which there are ----

    /** The update known for [game], as it is installed now. */
    fun of(updates: Map<String, SteamInstallPlan>, game: InstalledSteamGame): SteamInstallPlan? = updates[game.key]?.takeIf { it.update?.manifests == game.manifests }

    private fun file(context: Context) = File(context.applicationContext.filesDir, "steam-updates.json")

    /** What an earlier run of the app found. Reads the storage. */
    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val found = LinkedHashMap<String, SteamInstallPlan>()
        try {
            val list = JSONObject(file(context).readText()).getJSONArray("updates")
            for (i in 0 until list.length()) {
                val json = list.getJSONObject(i)
                val copy = json.optString("copyId")
                if (copy.isNotEmpty() && !SteamCopies.valid(copy)) continue
                val plan = SteamUnfinished.plan(json, library, copy) ?: continue
                if (SteamUninstaller.find(library, plan.appId, copy)?.manifests == plan.update?.manifests) found[plan.key] = plan
            }
        } catch (e: IOException) {
            // None yet.
        } catch (e: JSONException) {
            Log.w(TAG, "The list of updates is damaged: ${e.message}")
        }
        mutableAvailable.value = found + mutableAvailable.value
    }

    @Synchronized
    private fun change(context: Context, change: (Map<String, SteamInstallPlan>) -> Map<String, SteamInstallPlan>) {
        load(context)
        val next = change(mutableAvailable.value)
        if (next == mutableAvailable.value) return
        mutableAvailable.value = next
        val list = JSONArray().also { a -> next.values.forEach { a.put(SteamUnfinished.json(it)) } }
        val tmp = File(file(context).path + ".tmp")
        try {
            tmp.writeText(JSONObject().put("updates", list).toString())
            if (!tmp.renameTo(file(context))) tmp.delete()
        } catch (e: IOException) {
            tmp.delete()
        }
    }

    /** Looks at [infos], Steam's data as it is now, for updates of the installed copies. Without [owned] nothing is decided: a DLC would seem to be missing. */
    fun check(context: Context, infos: Collection<SteamAppInfo>, owned: Set<Long>?) {
        if (owned == null || infos.isEmpty()) return
        val found = HashMap<String, SteamInstallPlan>()
        val looked = HashSet<String>()
        for (info in infos) {
            val copies = SteamUninstaller.copies(library, info.appId)
            for (game in copies) {
                looked.add(game.key)
                SteamUpdateRules.plan(info, game, owned, copies - game, library)?.let { found[game.key] = it }
            }
        }
        change(context) { before ->
            // The size that was found out stays with an update that is still the same.
            val sized = found.mapValues { (key, plan) -> before[key]?.takeIf { it.files == plan.files && it.update?.manifests == plan.update?.manifests } ?: plan }
            before.filterKeys { it !in looked } + sized
        }
        if (found.isNotEmpty()) Log.i(TAG, "Updates: " + found.values.joinToString { "${it.name} ${it.update?.buildId} -> ${it.buildId}" })
    }

    /** Asks Steam about the installed games, when that was not done for some hours. Returns at once; does nothing while a game runs or nobody is signed in. */
    @JvmStatic
    fun look(context: Context) {
        val app = context.applicationContext
        if (looking || OpenSession.isOpen) return
        looking = true
        Thread({
            try {
                load(app)
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val since = System.currentTimeMillis() - prefs.getLong(KEY_LOOKED, 0)
                val ids = SteamUninstaller.all(library).filter(SteamUpdateRules::follows).map { it.appId }.distinct()
                if ((since in 0 until EVERY_MILLIS) || ids.isEmpty() || SteamAccounts.account(app) == null) return@Thread
                val session = SteamLibraryHub.acquire(app)
                try {
                    check(app, session.appInfos(ids).values, session.ownedAppIds())
                    prefs.edit().putLong(KEY_LOOKED, System.currentTimeMillis()).apply()
                } finally {
                    SteamLibraryHub.release()
                }
            } catch (e: IOException) {
                Log.i(TAG, "Not looked for updates: ${e.message}")
            } catch (e: RuntimeException) {
                Log.w(TAG, "Not looked for updates", e)
                SteamErrors.report(SteamErrors.UPDATE, e)
            } finally {
                looking = false
            }
        }, "steam-updates").apply { isDaemon = true }.start()
    }

    /** Finds out how much an update downloads, from Steam's file lists. Blocks on the network; nothing happens when that does not work. */
    fun size(context: Context, plan: SteamInstallPlan) {
        if ((plan.update?.downloadBytes ?: 0) > 0) return
        val folder = File(context.cacheDir, "steam-update-lists/${plan.appId}-${plan.copyId}")
        try {
            val stage = SteamUpdateStage(plan, folder = folder)
            // Reading a whole game only to say a number is not worth it.
            if (!stage.quick) return
            stage.missingLists()?.let { request ->
                val session = SteamLibraryHub.acquire(context)
                try { session.fetchLists(request) } finally { SteamLibraryHub.release() }
            }
            val sized = sized(plan, stage.compare().downloadBytes)
            change(context) { map -> if (map[plan.key]?.files == plan.files) map + (plan.key to sized) else map }
        } catch (e: IOException) {
            Log.i(TAG, "The size of the update of ${plan.name} is not known: ${e.message}")
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun sized(plan: SteamInstallPlan, bytes: Long) = SteamInstallPlan(
        plan.appId, plan.name, plan.installDir, plan.buildId, plan.platform, plan.branch, plan.language, plan.picks, plan.library, plan.copyId, plan.title, plan.versionId, plan.versionLabel,
        plan.update?.let { SteamUpdateBase(it.buildId, it.manifests, bytes) })

    // ---- putting one in place ----

    /**
     * Puts a downloaded and checked update in the game's place. False when it has to wait because a game runs: it is done when that is closed, or at the next start of the app.
     * @throws IOException when it did not work; it can be tried again
     */
    fun swap(context: Context, plan: SteamInstallPlan): Boolean = synchronized(swapping) {
        val stage = SteamUpdateStage(plan)
        if (!stage.ready) return@synchronized true
        // Half in place it has to be finished, whatever runs.
        if (OpenSession.isOpen && !stage.begun) {
            mutableWaiting.value += plan.key
            return@synchronized false
        }
        val old = SteamUninstaller.find(library, plan.appId, plan.copyId)
        stage.swap(SteamAccounts.account(context)?.steamId ?: 0, System.currentTimeMillis() / 1000)
        SteamUnfinished.remove(plan)
        mutableWaiting.value -= plan.key
        change(context) { it - plan.key }
        Log.i(TAG, "${plan.name} (${plan.copyId.ifEmpty { "main" }}) is build ${plan.buildId} now")
        val now = SteamUninstaller.find(library, plan.appId, plan.copyId)
        if (old != null && now != null) SteamGameLibrary.moved(context, old, now)
        true
    }

    /** Puts in place what waits for it. Reads the storage: off the main thread. */
    fun swapWaiting(context: Context) {
        for (found in SteamUnfinished.all(library)) {
            if (found.plan.update == null || !SteamUpdateStage(found.plan).ready) continue
            try {
                swap(context, found.plan)
            } catch (e: IOException) {
                Log.w(TAG, "The update of ${found.plan.name} is not in place: ${e.message}")
                SteamErrors.report(SteamErrors.UPDATE, e, found.plan.appId, listOf(found.plan.title, found.plan.name, found.plan.installDir))
            }
        }
    }

    /** Before a session starts its programs: waits for an update that is being put in place, and finishes one that was cut off. Off the main thread. */
    @JvmStatic
    fun beforeSession(context: Context) {
        try {
            synchronized(swapping) { }
            for (found in SteamUnfinished.all(library)) if (found.plan.update != null && SteamUpdateStage(found.plan).begun) swap(context, found.plan)
        } catch (e: IOException) {
            Log.w(TAG, "An update could not be finished before the session: ${e.message}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "An update could not be finished before the session", e)
            SteamErrors.report(SteamErrors.UPDATE, e)
        }
    }
}
