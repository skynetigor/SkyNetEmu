package com.skynetemu.app.steamaccount

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamSessionLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aLineHasTheTimeTheEventTheResultAndTheTokenAge() {
        val log = SteamSessionLog(File(tmp.root, "log.txt")) { 1_700_000_000_000L }
        log.add("check", "VALID", 3600)
        assertEquals(listOf("2023-11-14T22:13:20Z event=check result=VALID token_age_s=3600"), log.lines())
    }

    @Test
    fun aValueThatLooksLikeATokenIsNeverWritten() {
        val log = SteamSessionLog(File(tmp.root, "log.txt")) { 0L }
        log.add("sign_in", "eyJhbGciOiJub25lIn0." + "x".repeat(300))
        assertTrue(log.lines().single().contains("[redacted]"))
        assertFalse(log.lines().single().contains("eyJ"))
    }

    @Test
    fun theFileStaysSmall() {
        val f = File(tmp.root, "log.txt")
        val log = SteamSessionLog(f) { 0L }
        repeat(5000) { log.add("check", "VALID", 1) }
        assertTrue(f.length() < 200 * 1024)
        assertTrue(log.lines().size in 1..5000)
    }
}
