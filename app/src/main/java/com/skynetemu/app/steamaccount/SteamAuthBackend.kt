package com.skynetemu.app.steamaccount

/**
 * The part that talks to Steam, as the sign-in screen needs it. The real one is [JavaSteamBackend] (the only class that touches JavaSteam);
 * the tests use a fake. Events reach a [Listener] from any thread.
 */
interface SteamAuthBackend {
    /** Signs in with the account name and password. Steam may then ask for a code or an approval, through the [listener]. */
    fun signIn(account: String, password: CharArray, listener: Listener): Attempt

    /** Signs in with a QR code that the Steam mobile app scans; the code is delivered through [Listener.onQr] and refreshed when Steam changes it. */
    fun signInWithQr(listener: Listener): Attempt

    /** Asks Steam whether the stored sign-in is still accepted: connects, logs on, disconnects. No logoff is sent (that would end the session). Blocks. */
    fun check(account: SteamAccount): SessionCheck

    /** The explicit sign-out: ends the session with Steam (the one place a logoff is sent). Blocks. True when Steam confirmed it. */
    fun signOut(account: SteamAccount): Boolean

    /** One sign-in in progress. */
    interface Attempt {
        /** The code the person typed, for the question Steam last asked. */
        fun submitCode(code: String)

        /** "Enter a code instead" while Steam waits for an approval in the mobile app. */
        fun useCodeInstead()

        /** Abandons the attempt and closes the connection. Safe to call more than once. */
        fun cancel()
    }

    interface Listener {
        /** Steam sent a code by email. [emailHint] is the masked address Steam gives, when it gives one. */
        fun onEmailCode(emailHint: String?, previousWasWrong: Boolean)

        /** The code comes from the Steam mobile app. */
        fun onDeviceCode(previousWasWrong: Boolean)

        /** Steam waits for the person to approve in the mobile app. [canEnterCode] when a code could be used instead. */
        fun onApproval(canEnterCode: Boolean)

        /** A new QR challenge to show (the first one, and each time Steam rotates it). */
        fun onQr(url: String)

        fun onSuccess(success: AuthSuccess)

        fun onFailure(failure: AuthFailure)
    }
}

/** A finished sign-in: the account and its refresh token (a secret: left out of [toString]). */
class AuthSuccess(val accountName: String, val steamId: Long, val refreshToken: String) {
    override fun toString(): String = "AuthSuccess(accountName=$accountName, steamId=$steamId)"
}

/**
 * Why a sign-in or a check did not work. [eresult] is Steam's number (0 when there is none), [network] a connection problem
 * (no route, timeout, closed socket), [cancelled] the person gave up.
 */
class AuthFailure(val eresult: Int = 0, val network: Boolean = false, val cancelled: Boolean = false) {
    override fun toString(): String = "AuthFailure(eresult=$eresult, network=$network, cancelled=$cancelled)"
}

enum class SessionState {
    /** Steam accepted the stored sign-in. */
    VALID,

    /** Steam refused it (revoked, expired, password changed): the person has to sign in again. */
    REJECTED,

    /** Steam could not be reached: nothing is known. */
    OFFLINE,

    /** Something else went wrong; nothing is known. */
    ERROR,
}

class SessionCheck(val state: SessionState, val eresult: Int = 0)
