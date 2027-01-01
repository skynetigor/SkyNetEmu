package com.skynetemu.app.steam

import com.skynetemu.app.steamhost.HostState
import com.skynetemu.app.steamhost.SteamHostWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeoutException

class SteamErrorsTest {
    @Test
    fun `names, files, ids and tokens are taken out`() {
        fun clean(text: String, vararg names: String) = SteamErrors.clean(text, names.toList())
        assertEquals("No room for <name> in <path>", clean("No room for My Secret Game in /storage/emulated/0/My", "My Secret Game"))
        assertEquals("Could not write <path>", clean("Could not write maps/level1/terrain.bin"))
        assertEquals("Could not write <path> again", clean("Could not write /sdcard/My Great Game/the save 1/a.dat again"))
        assertEquals("Could not write <path>", clean("Could not write data\\save01.dat"))
        assertEquals("Could not write <file>", clean("Could not write save01.dat"))
        assertEquals("The cloud file <file> did not arrive intact.", clean("The cloud file Ihor first save.sav did not arrive intact."))
        assertEquals("Steam Cloud did not take <file>", clean("Steam Cloud did not take Ihor first save"))
        assertEquals("user <id> token <token>", clean("user 76561198000000001 token eyJhbGciOi.abc.def"))
    }

    @Test
    fun `what explains a failure stays`() {
        for (text in listOf(
            "Steam did not accept the sign-in (ServiceUnavailable).",
            "Unable to resolve host cache1-fra1.steamcontent.com",
            "java.util.concurrent.TimeoutException <- java.net.SocketTimeoutException(timeout)",
            "There is not enough room: 51200 MB are needed and 1024 MB are free.",
            "Valve's server answered 503",
        )) assertEquals(text, SteamErrors.clean(text).replace('\u2019', '\''))
    }

    @Test
    fun `the cause behind a plain sentence is sent with it`() {
        val error = IOException("Cannot reach Steam. Check your connection and try again.", IOException("signing in", TimeoutException()))
        assertEquals("Cannot reach Steam. Check your connection and try again. <- IOException(signing in) <- TimeoutException", SteamErrors.describe(error))
    }

    @Test
    fun `the facts survive a long text`() {
        val message = SteamErrors.message("x".repeat(500), "euro-truck-simulator-2", true)
        assertEquals(300, message.length)
        assertTrue(message.endsWith(" game=euro-truck-simulator-2 internet=yes"))
    }

    private fun state(name: String, detail: String = "") = HostState(name, detail, 0)

    @Test
    fun `a host that signs in, or starts offline as asked, is no error`() {
        val online = SteamHostWatch.Progress(offline = false)
        assertNull(online.next(null, 0))
        assertNull(online.next(state("starting"), 20_000))
        assertNull(online.next(state("logged_on"), 30_000))
        assertTrue(online.over)
        assertNull(SteamHostWatch.Progress(offline = true).next(state("offline"), 1_000))
    }

    @Test
    fun `a host without a connection is reported with its reason, and followed to its offline start`() {
        val watch = SteamHostWatch.Progress(offline = false)
        assertEquals("timeout", watch.next(state("failed", "timeout"), 40_000))
        assertNull("the same reason once", watch.next(state("failed", "timeout"), 40_250))
        assertFalse(watch.over)
        assertEquals("offline_not_ready", watch.next(state("failed", "offline_not_ready"), 45_000))
        assertEquals("went_offline", SteamHostWatch.Progress(offline = false).next(state("offline"), 45_000))
    }

    @Test
    fun `a host that never gets anywhere is stuck`() {
        val watch = SteamHostWatch.Progress(offline = false)
        assertNull("a slow start of Windows is not the host's", watch.next(null, 200_000))
        assertNull(watch.next(state("starting"), 10_000))
        assertNull(watch.next(state("starting"), 129_000))
        assertEquals("stuck_starting", watch.next(state("starting"), 130_000))
        assertTrue(watch.over)
    }
}
