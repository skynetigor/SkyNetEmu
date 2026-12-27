package com.skynetemu.app.steamlibrary

import android.content.Context
import com.winlator.cmod.core.AppUtils
import java.io.File

/** Debug builds only: when /sdcard/Winlator/steam-cloud-probe.txt holds an app id, lists what Steam Cloud has for it into /sdcard/Winlator/logs/steam-cloud-probe.txt (read-only). */
object SteamCloudProbe {
    @JvmStatic
    fun runIfRequested(context: Context) {
        if (!AppUtils.isDebugBuild(context)) return
        val trigger = File("/storage/emulated/0/Winlator/steam-cloud-probe.txt")
        val text = try { trigger.takeIf { it.isFile }?.readText()?.trim() } catch (e: Exception) { null } ?: return
        trigger.delete()
        if (text.startsWith("upload ")) { uploadTest(context, text.removePrefix("upload ").trim().toIntOrNull() ?: return); return }
        val appId = text.toIntOrNull() ?: return
        val out = File("/storage/emulated/0/Winlator/logs/steam-cloud-probe.txt")
        try {
            val session = SteamLibraryHub.acquire(context)
            try {
                out.writeText(session.cloudFiles(appId).joinToString("\n") + "\n")
            } finally {
                SteamLibraryHub.release()
            }
        } catch (e: Exception) {
            out.writeText("failed: $e\n")
        }
    }

    /** A round trip against a test app (never a game with real saves): a throwaway file is sent by the sync, read back through the cloud list, downloaded, and deleted. */
    private fun uploadTest(context: Context, appId: Int) {
        val out = File("/storage/emulated/0/Winlator/logs/steam-cloud-probe.txt")
        val log = StringBuilder()
        try {
            val session = SteamLibraryHub.acquire(context)
            try {
                val folder = File(context.cacheDir, "cloud-test-$appId").apply { deleteRecursively() }
                File(folder, "remote").mkdirs()
                val name = "skynet-sync-test.txt"
                File(folder, "remote/$name").writeText("hello from SkyNetEmu " + System.currentTimeMillis())
                val result = SteamCloudSync(session, appId, folder).afterGame()
                log.append("uploaded=${result.uploaded} skipped=${result.skipped}\n")
                val listed = session.cloudList(appId).files.firstOrNull { it.name == name }
                log.append("in the cloud: ${listed?.let { "${it.name} ${it.size} bytes" } ?: "NOT FOUND"}\n")
                if (listed != null) log.append("downloaded back: ${String(session.cloudDownload(appId, listed))}\n")
                log.append("deleted: ${session.cloudDelete(appId, name)}\n")
                log.append("after delete: ${session.cloudList(appId).files.any { it.name == name }}\n")
                folder.deleteRecursively()
            } finally {
                SteamLibraryHub.release()
            }
        } catch (e: Exception) {
            log.append("failed: $e\n")
        }
        out.writeText(log.toString())
    }
}
