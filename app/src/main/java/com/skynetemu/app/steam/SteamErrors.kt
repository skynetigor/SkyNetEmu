package com.skynetemu.app.steam

import android.content.Context
import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.steamhost.SteamOffline
import com.skynetemu.app.steamlibrary.SessionEndedException
import com.skynetemu.app.steamlibrary.SteamDownloadTask
import com.winlator.cmod.SkyNetApplication
import com.winlator.cmod.gameprofile.GameProfileCatalog
import com.winlator.cmod.telemetry.Telemetry
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * What goes wrong with Steam in the app, for telemetry (only when the person turned it on): the step, a short reason and whether there was internet. An account, a file's
 * name or a game's name is never sent; a game is named by its id of the public game list, and is "other" when it is not in the list.
 */
object SteamErrors {
    const val SIGN_IN = "steam_sign_in"
    const val CONNECT = "steam_connect"
    const val RUNTIME = "steam_runtime"
    const val LIBRARY = "steam_library"
    const val PAGE = "steam_page"
    const val DOWNLOAD = "steam_download"
    const val UPDATE = "steam_update"
    const val SETUP = "steam_setup"
    const val LAUNCH = "steam_launch"
    const val HOST = "steam_host"
    const val CLOUD = "steam_cloud"

    private const val MAX_PER_RUN = 200
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-errors").apply { isDaemon = true } }
    private val sent = HashSet<String>()
    private val seen: MutableSet<Throwable> = Collections.newSetFromMap(WeakHashMap())

    /** Each different failure is sent once per run of the app. [names] are texts that must not be in [detail] (the game's name, its folder). */
    @JvmStatic
    @JvmOverloads
    fun report(step: String, type: String, detail: String = "", appId: Long = 0, names: List<String> = emptyList(), frames: String? = null) {
        if (!Telemetry.isEnabled()) return
        val text = clean(detail, names)
        synchronized(sent) { if (sent.size >= MAX_PER_RUN || !sent.add("$step|$type|$text|$appId")) return }
        worker.execute {
            val app: Context? = SkyNetApplication.instance
            val message = message(text, if (appId == 0L || app == null) null else listedId(app, appId), app?.let(SteamOffline::hasNetwork))
            Telemetry.event("skynet.error", step, "failure", "skynet.error.stage", step, "error.type", code(type), "error.message", message, "error.stack_trace", frames)
        }
    }

    /** A caught failure. One that was sent already, where it happened, is not sent again by the screens it passes through. */
    @JvmStatic
    @JvmOverloads
    fun report(step: String, error: Throwable, appId: Long = 0, names: List<String> = emptyList()) {
        if (!Telemetry.isEnabled() || error.message?.startsWith("You are not signed in") == true) return
        synchronized(seen) { if (!seen.add(error)) return }
        val type = if (error is SessionEndedException) "session_ended" else error.javaClass.simpleName
        report(step, type, describe(error), appId, names, if (error is RuntimeException) frames(error) else null)
    }

    /** A Steam download or update that ended badly, as the Downloads screen shows it. */
    fun downloadEnded(entry: DownloadEntry) {
        val message = (entry.state as? DownloadState.Failed)?.message ?: return
        val plan = (entry.task as? SteamDownloadTask)?.plan ?: return
        val percent = if (entry.totalBytes > 0) " at=${(entry.fetched * 100 / entry.totalBytes).coerceIn(0, 100)}%" else ""
        report(if (plan.update == null) DOWNLOAD else UPDATE, downloadType(message), message + " platform=" + plan.platform + percent,
            plan.appId, listOf(plan.title, plan.name, plan.installDir, plan.versionLabel))
    }

    internal fun downloadType(message: String) = when {
        message.startsWith("There is not enough room") -> "no_space"
        message.startsWith("Cannot reach Steam") || message.startsWith("The connection to Steam ended") -> "no_connection"
        message.startsWith("The game is installed, but") -> "linux_runtime"
        else -> "failed"
    }

    /** The message and the chain of causes, which says what "Cannot reach Steam" really was. */
    internal fun describe(error: Throwable): String {
        val out = StringBuilder(error.message ?: "")
        var cause = error.cause
        var depth = 0
        while (cause != null && depth++ < 4) {
            out.append(" <- ").append(cause.javaClass.simpleName)
            val message = cause.message
            if (!message.isNullOrEmpty() && !message.contains(cause.cause?.javaClass?.name ?: "\u0000")) out.append('(').append(message).append(')')
            cause = cause.cause
        }
        return out.toString().trim()
    }

    /** Where it happened, without any message. */
    private fun frames(error: Throwable) = error.javaClass.name + error.stackTrace.take(20).joinToString("") { "\n  at ${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }

    internal fun message(text: String, game: String?, network: Boolean?): String {
        val facts = listOfNotNull(game?.let { "game=$it" }, network?.let { "internet=" + if (it) "yes" else "no" }).joinToString(" ")
        return listOf(text.take(300 - facts.length - 1), facts).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun listedId(context: Context, appId: Long) = try { GameProfileCatalog.bySteamAppId(context, appId.toString())?.id } catch (e: RuntimeException) { null } ?: "other"

    internal fun code(type: String) = type.replace(Regex("[^A-Za-z0-9_.-]+"), "_").take(64).ifEmpty { "unknown" }

    private val CLOUD_FILE = Regex("(cloud file|did not take) .+?(?= is encrypted| did not arrive| <- |$)")
    // With the words between two parts of a path: folders can have spaces in their names.
    private val PATH = Regex("\\S*[/\\\\]\\S*(?: (?:[^\\s:/\\\\]+ ){0,4}[^\\s:/\\\\]*[/\\\\]\\S*)*")
    private val FILE = Regex("(?<![\\w.])[\\w.()\\[\\]-]*\\w\\.(?!(?:com|net|org|io)\\b)[A-Za-z][A-Za-z0-9]{0,4}\\b(?!\\.)")
    private val STEAM_ID = Regex("\\b7656\\d{13}\\b")
    private val TOKEN = Regex("\\beyJ\\S+")

    /** Takes names, paths, file names, Steam ids and tokens out. Telemetry's own scrubbing comes after it. */
    internal fun clean(detail: String, names: List<String> = emptyList()): String {
        var text = detail.replace(Regex("\\s+"), " ").trim()
        for (name in names.filter { it.length > 1 }.sortedByDescending { it.length }) text = text.replace(name, "<name>", ignoreCase = true)
        text = CLOUD_FILE.replace(text, "$1 <file>")
        text = TOKEN.replace(text, "<token>")
        text = PATH.replace(text, "<path>")
        text = FILE.replace(text, "<file>")
        text = STEAM_ID.replace(text, "<id>")
        // The scrubbing takes what stands between two apostrophes for a quoted name.
        return Regex("(?<=\\w)'(?=\\w)").replace(text, "\u2019")
    }
}
