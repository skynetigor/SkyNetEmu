package com.winlator.cmod.linux

import android.content.Context
import android.util.Log
import com.skynetemu.app.steamlibrary.SteamLinuxTools
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.TarCompressorUtils
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Valve's old Linux runtime ("scout"): the libraries Linux games of its time were built against and today's systems have no more. Steam installs it with a game; for a
 * game from a folder of the person's own it comes from Valve's public server, one fixed version, and needs no account.
 */
object LinuxScout {
    private const val TAG = "LinuxScout"
    private const val VERSION = "1.0.20261021.266054"
    private const val URL = "https://repo.steampowered.com/steamrt-images-scout/snapshots/$VERSION/SteamLinuxRuntime.tar.xz"
    private const val SHA256 = "3d79887a98a24f3b5dc5506087715682ecf8150ec5d9c50efb22c030f91eb781"

    private fun ownFolder(context: Context) = File(context.filesDir, "linux-scout")

    /** The runtime's folder (`.../steam-runtime`): the one of a Steam library on this device, else the app's own copy; null when there is none. */
    @JvmStatic
    fun find(context: Context, container: Container): File? {
        val libraries = listOfNotNull(File(container.linuxHomeDir, ".local/share/Steam"), SteamLinuxTools.library(context))
        return (libraries.filter(SteamLinuxTools::scoutInstalled).map(SteamLinuxTools::scoutFolder) + File(ownFolder(context), "SteamLinuxRuntime"))
            .map { File(it, "steam-runtime") }.firstOrNull { it.isDirectory }
    }

    /** Downloads the app's own copy. Blocking. */
    @JvmStatic
    @Throws(IOException::class)
    fun install(context: Context, status: (String) -> Unit) {
        val archive = File(context.cacheDir, "linux-scout.tar.xz")
        val staging = File(context.filesDir, "linux-scout.new")
        try {
            val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
            val digest = MessageDigest.getInstance("SHA-256")
            client.newCall(Request.Builder().url(URL).build()).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) throw IOException("The server answered ${response.code}")
                val total = body.contentLength()
                archive.outputStream().use { output ->
                    val input = body.byteStream()
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    var shown = -1L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        val percent = if (total > 0) done * 100 / total else 0
                        if (percent != shown) { shown = percent; status("Downloading old Linux libraries… $percent%") }
                    }
                }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != SHA256) throw IOException("The download is damaged")
            status("Unpacking old Linux libraries…")
            FileUtils.delete(staging)
            staging.mkdirs()
            if (!TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, archive, staging) || !File(staging, "SteamLinuxRuntime/steam-runtime").isDirectory)
                throw IOException("The download could not be unpacked")
            FileUtils.delete(ownFolder(context))
            if (!staging.renameTo(ownFolder(context))) throw IOException("The libraries could not be put in place")
            Log.i(TAG, "Installed $VERSION")
        } finally {
            archive.delete()
            FileUtils.delete(staging)
        }
    }
}
