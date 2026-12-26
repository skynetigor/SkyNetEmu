package com.skynetemu.app.steamaccount

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamSignInMessagesTest {
    @Test
    fun eachKnownResultHasItsOwnSentence() {
        assertTrue(SteamSignInMessages.forResult(5).contains("not right"))
        assertTrue(SteamSignInMessages.forResult(84).contains("few minutes"))
        assertEquals(SteamSignInMessages.WRONG_CODE, SteamSignInMessages.forResult(65))
        assertTrue(SteamSignInMessages.forResult(27).contains("expired"))
        assertTrue(SteamSignInMessages.forResult(15).contains("website"))
    }

    @Test
    fun aNetworkProblemIsNeverReportedAsAWrongPassword() {
        assertEquals(SteamSignInMessages.NO_NETWORK, SteamSignInMessages.forFailure(AuthFailure(eresult = 5, network = true)))
    }

    @Test
    fun anUnknownResultNamesTheNumberAndNothingElse() {
        assertEquals("Sign-in did not work (code 999). Try again.", SteamSignInMessages.forResult(999))
        assertFalse(SteamSignInMessages.forFailure(AuthFailure(eresult = 2)).contains("Fail"))
    }
}
