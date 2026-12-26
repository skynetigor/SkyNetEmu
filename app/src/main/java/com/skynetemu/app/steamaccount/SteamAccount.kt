package com.skynetemu.app.steamaccount

import java.util.Base64

/**
 * The Steam account signed in on this device: who it is and the long-lived sign-in Steam gave the app (a refresh token for the Steam *client*,
 * valid for months). The token is a secret: it is never printed, logged or put in a message; [toString] leaves it out.
 */
class SteamAccount(
    val accountName: String,
    val steamId: Long,
    val refreshToken: String,
    /** When the person signed in here (epoch milliseconds). */
    val signedInAtMillis: Long,
) {
    /** When Steam issued the token (epoch seconds, from the token itself), or 0 when it cannot be read. */
    val tokenIssuedAtSeconds: Long get() = SteamToken.issuedAtSeconds(refreshToken)

    override fun toString(): String = "SteamAccount(accountName=$accountName, steamId=$steamId)"
}

/** What can be told about a Steam token without asking Steam. */
object SteamToken {
    private val field = Regex("\"(iat|exp)\"\\s*:\\s*(\\d+)")

    /** The `iat` (issued at, seconds) of the token, 0 if it is not a readable token. */
    fun issuedAtSeconds(token: String): Long = claim(token, "iat")

    /** The `exp` (expires, seconds) of the token, 0 if it is not a readable token. */
    fun expiresAtSeconds(token: String): Long = claim(token, "exp")

    private fun claim(token: String, name: String): Long {
        val parts = token.split('.')
        if (parts.size != 3) return 0
        return try {
            val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
            field.findAll(payload).firstOrNull { it.groupValues[1] == name }?.groupValues?.get(2)?.toLong() ?: 0
        } catch (e: IllegalArgumentException) {
            0
        }
    }
}
