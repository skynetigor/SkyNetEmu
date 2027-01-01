package com.skynetemu.app.steamhost

import android.content.Context
import android.util.Log
import com.skynetemu.app.steam.SteamErrors
import com.skynetemu.app.steamaccount.SteamAccounts
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * A Windows game that uses the app's own Steam sign-in (shortcut extra `steamAppClient=1`, with `steamAppId=<Steam app id>` for a game that checks it):
 * instead of starting the game's program directly, the session starts a small batch file in the container that starts the host program (it signs the
 * account in with Valve's client library and registers as the running Steam), waits for it, and starts the game. No Steam client is installed or started.
 */
object SteamAppClientLaunch {
    private const val TAG = "SteamAppClient"
    const val EXTRA = "steamAppClient"
    const val EXTRA_APP_ID = "steamAppId"

    /** "1": the host starts offline: the account is not signed in to Steam's servers, so another device of the account keeps its game session. */
    const val EXTRA_OFFLINE = "steamOffline"

    @JvmStatic
    fun enabled(shortcut: Shortcut?): Boolean = shortcut != null && shortcut.getExtra(EXTRA) == "1"

    /** The answer of [prepare]: the arguments that start the game through the host, or why the game cannot use the sign-in now (shown to the person; the game then starts the normal way). */
    sealed interface LaunchPreparation

    class Refusal(val message: String) : LaunchPreparation

    /** The [Refusal] with this message, reported as [reason]. */
    fun refuse(reason: String, message: String): Refusal {
        SteamErrors.report(SteamErrors.LAUNCH, reason, "platform=windows")
        return Refusal(message)
    }

    /** The arguments of winhandler.exe that replace the normal ones. */
    class Prepared(val winhandlerArguments: String) : LaunchPreparation

    /**
     * Stages the host in the container and writes the batch file; returns the arguments for winhandler.exe that start it, or a [Refusal].
     * @param exeDir the game's folder as a DOS path (`D:\Games\X`), @param file the program's file name, @param arguments its arguments.
     */
    fun prepare(context: Context, container: Container, shortcut: Shortcut, exeDir: String, file: String, arguments: String): LaunchPreparation {
        if (!Regex("^[A-Za-z]:\\\\.*").matches(exeDir)) return refuse("no_windows_path", "The game's folder is not a Windows path ($exeDir).")
        val account = SteamAccounts.account(context) ?: return refuse("not_signed_in", "Sign in to Steam first (Settings > Steam).")
        val runtime = SteamAccounts.runtime(context)
        if (!runtime.isInstalled()) return refuse("no_runtime", "The Steam runtime is not installed (Settings > Steam).")
        val driveC = File(container.rootDir, ".wine/drive_c")
        val chosen = shortcut.getExtra(EXTRA_OFFLINE)
        val network = SteamOffline.hasNetwork(context)
        val start = SteamOffline.decide(chosen, network, SteamOffline.savedLogin(SteamHostFiles.folderIn(driveC), account.steamId))
        if (start == SteamOffline.Start.NEVER_ONLINE) return refuse("never_online", SteamOffline.neverOnline(chosen))
        val offline = start == SteamOffline.Start.OFFLINE
        if (offline && chosen != "1") SteamOffline.tellNoNetwork(context)
        return try {
            val files = listOf("steamclient64.dll", "tier0_s64.dll", "vstdlib_s64.dll", "Steam.dll", "steamclient.dll", "tier0_s.dll", "vstdlib_s.dll").map { runtime.file(it) }
            val folder = SteamHostFiles.stage(driveC, files) { context.assets.open("steam/steamhost.exe").use { it.readBytes() } }
            File(folder, SteamLaunchScript.FILE).writeBytes(
                SteamLaunchScript.build(exeDir, file, arguments, shortcut.getExtra(EXTRA_APP_ID).ifEmpty { null }, offline).toByteArray(Charsets.ISO_8859_1))
            // An offline host is never given the token.
            SteamHostFiles.writeLogin(folder, account.accountName, account.steamId, if (offline) null else account.refreshToken)
            Log.i(TAG, "host staged in ${folder.path} for $file" + if (offline) " (offline)" else "")
            val appId = shortcut.getExtra(EXTRA_APP_ID).toLongOrNull() ?: 0L
            SteamHostWatch.start(folder, offline, "windows", appId)
            // The game's Steam Cloud saves (the host's Steam folder is the host folder itself), unless the host starts offline.
            if (appId != 0L && !offline) {
                com.skynetemu.app.steamlibrary.SteamCloudLaunch.beforeGame(context, folder, appId)
                com.skynetemu.app.steamlibrary.SteamCloudLaunch.afterGame(context, folder, File(folder, "stop.txt"), appId)
            }
            Prepared("/dir " + com.winlator.cmod.core.StringUtils.escapeDOSPath(SteamHostFiles.DOS_FOLDER) + " \"" + SteamLaunchScript.FILE + "\"")
        } catch (e: IOException) {
            Log.w(TAG, "cannot stage the host", e)
            SteamErrors.report(SteamErrors.LAUNCH, e)
            Refusal("The Steam sign-in could not be prepared: " + (e.message ?: e.javaClass.simpleName))
        }
    }
}

/** Downloads a file with OkHttp, resuming a partial one. */
object SteamRuntimeDownload {
    private val client by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    @Throws(IOException::class)
    fun fetch(url: String, target: File, progress: (Long, Long) -> Unit) {
        target.parentFile?.mkdirs()
        val have = if (target.isFile) target.length() else 0L
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        client.newCall(request).execute().use { response ->
            val resumed = response.code == 206
            if (!response.isSuccessful) throw IOException("Valve's server answered " + response.code)
            val body = response.body ?: throw IOException("Valve's server sent nothing")
            val start = if (resumed) have else 0L
            val total = start + body.contentLength().coerceAtLeast(0)
            RandomAccessFile(target, "rw").use { out ->
                if (!resumed) out.setLength(0)
                out.seek(start)
                val buffer = ByteArray(1 shl 16)
                var done = start
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        progress(done, total)
                    }
                }
            }
        }
    }
}
