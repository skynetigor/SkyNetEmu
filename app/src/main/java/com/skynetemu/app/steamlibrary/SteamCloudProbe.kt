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
        val appId = try { trigger.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() } catch (e: Exception) { null } ?: return
        trigger.delete()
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
}
