package com.skynetemu.app.routing

import com.skynetemu.core.api.routing.ExecutableEntry
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.core.api.routing.GameIdentifier
import com.skynetemu.core.api.routing.GameRule
import com.skynetemu.core.api.routing.VersionFileRule
import com.skynetemu.core.api.routing.VersionRule
import com.winlator.cmod.gameprofile.GameProfile

/**
 * Adapter from the existing registry data to the router's data rules. It reads [GameProfile] (unchanged) and builds
 * [GameRule]s; it lives in `:app` because `:core` cannot see app types.
 *
 * What is taken: the game id and name, the programs per platform (`windows.executables`, `linux.executables`) as entries whose group is the
 * platform key ([WINDOWS_GROUP], [LINUX_GROUP]), and each version's `versionFile` detector (path, head or tail, regex, from, until)
 * with the profile's default version as the fallback. What is not taken: Steam build id ranges and file size/hash detectors (they need the
 * store client or a hash of a large file; the router does not do either), `preferredPlatform` and `preferredContainer` (UI hints
 * today, see the inventory).
 */
object RegistryProfiles {
    const val WINDOWS_GROUP = "windows"
    const val LINUX_GROUP = "linux"

    fun identifier(profiles: List<GameProfile>): GameIdentifier = GameIdentifier(identificationRules(profiles))

    fun identificationRules(profiles: List<GameProfile>): List<GameRule> = profiles.map(::rule)

    private fun rule(profile: GameProfile): GameRule {
        val entries = profile.windowsExecutables.map { ExecutableEntry(it.replace('\\', '/'), WINDOWS_GROUP) } +
            profile.linuxExecutables.map { ExecutableEntry(it.replace('\\', '/'), LINUX_GROUP) }
        val versions = profile.versions.map { version ->
            val file = version.match?.versionFile
            VersionRule(
                id = version.id,
                isDefault = version.isDefault,
                versionFile = file?.let { VersionFileRule(it.path, it.head, it.tail, it.regex.pattern(), it.from, it.until) },
            )
        }
        return GameRule(GameId(profile.id), profile.name, entries, versions = versions)
    }
}
