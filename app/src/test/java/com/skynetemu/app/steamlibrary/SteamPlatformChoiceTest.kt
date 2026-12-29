package com.skynetemu.app.steamlibrary

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.cmod.gameprofile.GameProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SteamPlatformChoiceTest {
    private val both = listOf("windows", "linux")

    private fun profile(version: String, linux: String = """"linux": { "executables": ["bin/game"] },"""): GameProfile =
        GameProfile.parse("""{ "schema": 1, "id": "g", "name": "G", $linux "windows": { "executables": ["g.exe"] }, "versions": [ { "id": "v", "label": "v", "default": true $version } ] }""")!!

    @Test fun linuxIsPreselectedOnlyWithASetupOrWithoutAWindowsVersion() {
        assertEquals("linux", SteamPlatformChoice.preselect(both, true))
        assertEquals("windows", SteamPlatformChoice.preselect(both, false))
        assertEquals("linux", SteamPlatformChoice.preselect(listOf("linux"), false))
        assertEquals("windows", SteamPlatformChoice.preselect(listOf("windows"), true))
        assertEquals("", SteamPlatformChoice.preselect(emptyList(), true))
    }

    @Test fun aProfileThatIsBrokenBetterOnWindowsOrWithoutLinuxDoesNotCount() {
        assertTrue(SteamPlatformChoice.linuxHasSetup(profile("")))
        assertFalse(SteamPlatformChoice.linuxHasSetup(profile(""", "status": "broken"""")))
        assertFalse(SteamPlatformChoice.linuxHasSetup(profile(""", "preferredPlatform": "windows"""")))
        assertFalse(SteamPlatformChoice.linuxHasSetup(profile("", linux = "")))
        assertFalse(SteamPlatformChoice.linuxHasSetup(null))
    }

    @Test fun theBundledRegistryDecidesByAppId() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Euro Truck Simulator 2", SteamPlatformChoice.linuxHasSetup(context, 227300))
        assertFalse("a game without a profile", SteamPlatformChoice.linuxHasSetup(context, 413150))
    }

    @Test fun theNoteWarnsOnlyAboutALinuxVersionWithoutASetup() {
        assertNull(SteamPlatformChoice.note("linux", both, true))
        assertNull(SteamPlatformChoice.note("windows", both, false))
        assertTrue(SteamPlatformChoice.note("linux", both, false)!!.contains("Windows is the safer choice"))
        assertFalse(SteamPlatformChoice.note("linux", listOf("linux"), false)!!.contains("Windows"))
    }
}
