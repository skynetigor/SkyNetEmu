package com.skynetemu.app.platform

/**
 * Where the program of a shortcut comes from, DERIVED from data the shortcut already has (its program path and the kind of its
 * container). Nothing is stored or written: shortcut files of 0.2.x and 0.3 stay as they are and carry no source key.
 */
enum class GameSource {
    /** The Steam client of the Linux container (`steam://client`). */
    STEAM_CLIENT,

    /** A game installed in the container's Steam, started through the client (`steam://rungameid/<id>`). */
    STEAM_GAME,

    /** Any other program: a file the user picked (Linux) or a Windows program. */
    PROGRAM;

    companion object {
        /** The source of the program [path] in a container that is Linux or not. */
        @JvmStatic
        fun of(linuxContainer: Boolean, path: String?): GameSource {
            if (!linuxContainer) return PROGRAM
            val steam = AppPlatforms.steam()
            return when {
                steam.isClient(path) -> STEAM_CLIENT
                steam.isGame(path) -> STEAM_GAME
                else -> PROGRAM
            }
        }
    }
}
