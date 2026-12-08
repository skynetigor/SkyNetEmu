package com.skynetemu.steam

/**
 * The shortcut programs of Steam (decision D5: Linux only). A Steam shortcut's program is not a file but an address: the client itself
 * or one game installed in the container's Steam, started through the client. Pure rules, nothing is stored or written.
 */
object SteamPrograms {
    /** The shortcut program of the Steam client itself (not a file). */
    const val CLIENT_PROGRAM = "steam://client"

    /** The prefix of the shortcut program of a game installed in the container's Steam, followed by its app id. */
    const val GAME_PREFIX = "steam://rungameid/"

    fun isClient(path: String?): Boolean = CLIENT_PROGRAM == path

    fun isGame(path: String?): Boolean = path != null && path.startsWith(GAME_PREFIX) && path.length > GAME_PREFIX.length

    /** The Steam app id of a game program; call only when [isGame] is true. */
    fun appId(path: String): String = path.substring(GAME_PREFIX.length)

    /** Whether the program belongs to Steam at all (the client or one of its games). */
    fun owns(path: String?): Boolean = isClient(path) || isGame(path)
}
