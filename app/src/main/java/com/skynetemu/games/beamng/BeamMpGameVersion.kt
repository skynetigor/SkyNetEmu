package com.skynetemu.games.beamng

/**
 * The BeamNG.drive version the BeamMP mod accepts. The mod checks the game's minor version against one number (`compatibleVersion` in its
 * `scripts/BeamMP/modScript.lua`) and deactivates itself on any other: 40 up to BeamMP 4.23.1, 41 since 4.23.2 (2026-12-15), which is what the
 * launcher downloads from BeamMP's backend now. The patch level does not matter: every 0.41.x game is accepted. When BeamMP moves to another
 * minor version, [MINOR] is the one number to change; a launcher kept on an older mod would need the version chosen per mod, not per app.
 */
object BeamMpGameVersion {
    /** The minor version of BeamNG's `0.<minor>.<patch>` that the mod accepts. */
    const val MINOR = 41

    /** How the version is written in the editors' texts. */
    const val LABEL = "0.$MINOR.x"

    /** Whether [version] (BeamNG's `integrity.json` version, e.g. `0.41.0.0` or `0.41.2.1`) is one the mod accepts. */
    @JvmStatic
    fun accepts(version: String): Boolean = Regex("^0\\.$MINOR(\\.|$)").containsMatchIn(version.trim())

    /** The line for the disabled switch when [version] is not accepted; null when it is. */
    @JvmStatic
    fun unsupportedReason(version: String): String? {
        if (accepts(version)) return null
        val v = version.trim()
        val minor = Regex("^0\\.(\\d+)").find(v)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            minor != null && minor < MINOR -> "BeamMP's current mod needs BeamNG $LABEL; this game is $v. Update the game to $LABEL."
            minor != null -> "BeamMP does not support BeamNG $v yet; it works with $LABEL only."
            else -> "BeamMP works with BeamNG $LABEL only; the version of this game ($v) could not be understood."
        }
    }
}
