package com.skynetemu.app.steamaccount

/**
 * What the person reads when Steam says no. Steam's own error text is never shown (it can echo what was typed); the EResult number
 * picks one fixed, plain sentence that also says what to do next.
 */
object SteamSignInMessages {
    const val NO_NETWORK = "Cannot reach Steam. Check your connection and try again."
    const val TIMED_OUT = "Steam did not answer in time. Try again."
    const val WRONG_CODE = "That code is not right. Check it and try again."

    fun forFailure(failure: AuthFailure): String = when {
        failure.network -> NO_NETWORK
        else -> forResult(failure.eresult)
    }

    fun forResult(eresult: Int): String = when (eresult) {
        5, 8 -> "That account name or password is not right."                        // InvalidPassword, InvalidParam
        84, 87 -> "Steam is limiting sign-ins from here for a while. Try again in a few minutes."  // RateLimitExceeded, AccountLoginDeniedThrottle
        63 -> "Too many tries. Wait a few minutes and try again."                    // AccountLogonDenied-like throttling from Steam Guard
        16 -> TIMED_OUT                                                              // Timeout
        65, 88 -> WRONG_CODE                                                         // InvalidLoginAuthCode, TwoFactorCodeMismatch
        27, 71 -> "That code has expired. Ask for a new one and try again."          // Expired, ExpiredLoginAuthCode
        15, 17, 18, 20 -> "Steam would not let this account sign in. Try signing in on the Steam website first."  // AccessDenied, Banned-like
        3 -> "Steam is not available right now. Try again in a moment."              // NoConnection
        else -> "Sign-in did not work (code $eresult). Try again."
    }
}
