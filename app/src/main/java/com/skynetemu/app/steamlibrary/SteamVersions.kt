package com.skynetemu.app.steamlibrary

import android.content.Context
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.gameprofile.GameProfileCatalog
import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo

/** The versions of a game that can be installed on a platform. */
object SteamVersions {
    /**
     * The latest first, then the other branches (newest build first; one the registry knows is called by its version), then the older versions the registry knows by their
     * manifests only.
     */
    fun of(info: SteamAppInfo, profile: GameProfile?, platform: String): List<SteamVersionChoice> {
        val os = if (platform == "linux") GameProfile.Platform.LINUX else GameProfile.Platform.WINDOWS
        val sources = profile?.versions.orEmpty().mapNotNull { v -> v.steamSource(os)?.let { v to it } }
        val names = DepotSelection.branches(info, platform).map { it.name }.sortedBy { it != "public" }
        val branches = names.map { name ->
            val known = sources.firstOrNull { it.second.manifests.isEmpty() && it.second.branch == name }?.first
            SteamVersionChoice(name, if (name == "public") "Latest" else if (known != null) "${known.label} ($name)" else name)
        }
        val older = sources.filter { it.second.manifests.isNotEmpty() }.map { (version, source) ->
            SteamVersionChoice(source.branch, source.label.ifEmpty { version.label }, version.id, source.manifests, source.size)
        }
        return branches + older
    }

    /** The registry's profile of the game, from what is on hand (never the network), or null. */
    fun profile(context: Context, appId: Long): GameProfile? =
        GameProfileCatalog.bySteamAppId(context, appId.toString())?.let { GameProfileCatalog.game(context, it.id, false) }
}
