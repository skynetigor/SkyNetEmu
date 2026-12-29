package com.skynetemu.app.steamlibrary

import android.content.Context
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.gameprofile.GameProfileCatalog

/**
 * Which platform of a Steam game is selected before the person chooses. A Linux version is a large download that often cannot start here, so it is
 * selected only for a game whose profile has a Linux setup; every other game starts at Windows. Both stay selectable.
 */
object SteamPlatformChoice {
    /** Whether [profile] has a setup for the game's Linux version that is neither known to be broken nor worse than its Windows one. */
    fun linuxHasSetup(profile: GameProfile?): Boolean {
        if (profile == null || !profile.supports(GameProfile.Platform.LINUX)) return false
        val version = profile.defaultVersion() ?: return false
        return version.status != GameProfile.STATUS_BROKEN && version.preferredPlatform != GameProfile.Platform.WINDOWS
    }

    fun preselect(platforms: List<String>, linuxHasSetup: Boolean): String = when {
        "linux" in platforms && (linuxHasSetup || "windows" !in platforms) -> "linux"
        "windows" in platforms -> "windows"
        else -> platforms.firstOrNull().orEmpty()
    }

    /** A line under the choice, or null when there is nothing to say. */
    fun note(platform: String, platforms: List<String>, linuxHasSetup: Boolean): String? = when {
        platform != "linux" || linuxHasSetup -> null
        "windows" in platforms -> "SkyNetEmu has no setup for this game's Linux version, so it may not start. Windows is the safer choice."
        else -> "SkyNetEmu has no setup for this game's Linux version, so it may not start."
    }

    /** Reads what is on hand (the registry's cache or the copy in the app), never the network. */
    fun linuxHasSetup(context: Context, appId: Long): Boolean {
        val entry = GameProfileCatalog.bySteamAppId(context, appId.toString()) ?: return false
        return linuxHasSetup(GameProfileCatalog.game(context, entry.id, false))
    }
}
