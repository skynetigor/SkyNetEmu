package com.skynetemu.app.steamlibrary

import android.content.Context
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.gameprofile.GameProfileCatalog
import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo

/** A version to install. [choices] says what it is on each platform that Steam has files for. */
class SteamOffer(val label: String, val branch: String, val versionId: String, val choices: Map<String, SteamVersionChoice>)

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

    /**
     * The same versions for the person to choose from, one line each whatever platforms they have: Latest, the branches (newest build first), the older ones. [platforms] are the
     * depots' ones ("windows", "linux").
     */
    fun offers(info: SteamAppInfo, profile: GameProfile?, platforms: List<String>): List<SteamOffer> {
        val byVersion = LinkedHashMap<String, LinkedHashMap<String, SteamVersionChoice>>()
        for (platform in platforms) for (choice in of(info, profile, platform))
            byVersion.getOrPut(if (choice.versionId.isEmpty()) "b:${choice.branch}" else "v:${choice.versionId}") { LinkedHashMap() }[platform] = choice
        return byVersion.values.map { SteamOffer(it.values.first().label, it.values.first().branch, it.values.first().versionId, it) }.sortedWith(compareBy<SteamOffer> {
            if (it.versionId.isNotEmpty()) 2 else if (it.branch == "public") 0 else 1
        }.thenByDescending { if (it.versionId.isEmpty()) info.branches[it.branch]?.buildId ?: 0 else 0 })
    }

    /** The registry's profile of the game, from what is on hand (never the network), or null. */
    fun profile(context: Context, appId: Long): GameProfile? =
        GameProfileCatalog.bySteamAppId(context, appId.toString())?.let { GameProfileCatalog.game(context, it.id, false) }
}
