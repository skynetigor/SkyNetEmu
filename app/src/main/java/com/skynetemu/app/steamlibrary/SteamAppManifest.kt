package com.skynetemu.app.steamlibrary

/** One depot of an installed app as `appmanifest_<id>.acf` lists it. */
class InstalledDepot(val depotId: Long, val manifestId: String, val size: Long)

/**
 * Writes the text of Steam's `appmanifest_<id>.acf`: the file every reader of a Steam library (the app's own game list, the platform check, a real Steam client
 * or the host's library) takes as the record of one installed game. A finished install has StateFlags 4 (fully installed).
 */
object SteamAppManifest {
    fun text(
        appId: Long, name: String, installDir: String, buildId: Long, branch: String, language: String,
        depots: List<InstalledDepot>, sizeOnDisk: Long, ownerSteamId: Long, updatedSeconds: Long, platform: String = "",
        title: String = "", versionLabel: String = "",
    ): String {
        val out = StringBuilder()
        out.append("\"AppState\"\n{\n")
        fun line(key: String, value: String) = out.append("\t\"").append(esc(key)).append("\"\t\t\"").append(esc(value)).append("\"\n")
        line("appid", appId.toString())
        line("Universe", "1")
        line("name", name)
        line("StateFlags", "4")
        line("installdir", installDir)
        line("LastUpdated", updatedSeconds.toString())
        line("SizeOnDisk", sizeOnDisk.toString())
        line("StagingSize", "0")
        line("buildid", buildId.toString())
        line("LastOwner", ownerSteamId.toString())
        // Not Steam's: which build the app installed (a Steam client ignores the key), for the platform check without the client's app info.
        if (platform.isNotEmpty()) line("SkyNetPlatform", platform)
        // A further copy's own name ("Game (Windows)") and, for an older version of the registry, which one it is.
        if (title.isNotEmpty() && title != name) line("SkyNetTitle", title)
        if (versionLabel.isNotEmpty()) line("SkyNetVersion", versionLabel)
        line("AutoUpdateBehavior", "0")
        line("AllowOtherDownloadsWhileRunning", "0")
        line("ScheduledAutoUpdate", "0")
        out.append("\t\"InstalledDepots\"\n\t{\n")
        for (depot in depots) {
            out.append("\t\t\"").append(depot.depotId).append("\"\n\t\t{\n")
            out.append("\t\t\t\"manifest\"\t\t\"").append(esc(depot.manifestId)).append("\"\n")
            out.append("\t\t\t\"size\"\t\t\"").append(depot.size).append("\"\n\t\t}\n")
        }
        out.append("\t}\n")
        out.append("\t\"UserConfig\"\n\t{\n\t\t\"language\"\t\t\"").append(esc(language)).append("\"\n")
        if (branch != "public") out.append("\t\t\"BetaKey\"\t\t\"").append(esc(branch)).append("\"\n")
        out.append("\t}\n")
        out.append("\t\"MountedConfig\"\n\t{\n\t\t\"language\"\t\t\"").append(esc(language)).append("\"\n")
        if (branch != "public") out.append("\t\t\"BetaKey\"\t\t\"").append(esc(branch)).append("\"\n")
        out.append("\t}\n}\n")
        return out.toString()
    }

    private fun esc(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}
