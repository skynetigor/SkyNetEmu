package com.skynetemu.games.beamng.earth

import com.skynetemu.games.beamng.BeamNgSupport
import com.skynetemu.core.api.features.Support
import com.winlator.cmod.linux.LinuxEmulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** When BeamNG.Earth's switch can be turned on: the table of facts the editor and the launch both read. */
class EarthSupportTest {
    private val gb = 1024L * 1024 * 1024
    private fun facts(
        game: BeamNgSupport = BeamNgSupport.Available(File("/g")),
        emulator: String = LinuxEmulator.FEX,
        direct: Boolean = true,
        rootfs: Boolean = true,
        ram: Long = 16 * gb,
        free: Long = 100 * gb,
        cache: Int = 5,
        installed: Boolean = true,
    ) = EarthRules.Facts(game, emulator, direct, rootfs, ram, free, cache, installed)

    private fun reason(f: EarthRules.Facts) = (EarthRules.support(f) as? Support.Unsupported)?.reason

    @Test
    fun everythingInPlaceIsSupported() = assertEquals(Support.Supported, EarthRules.support(facts()))

    @Test
    fun aGameWithoutAStreamedWorldOrOnAnUnsupportedVersionSaysWhy() {
        assertEquals("This game has no streamed world.", reason(facts(game = BeamNgSupport.NotOffered)))
        assertEquals("old game", reason(facts(game = BeamNgSupport.Unavailable("old game"))))
    }

    @Test
    fun theRouteTheEmulatorAndTheRootFilesystemAreRequired() {
        assertTrue(reason(facts(emulator = LinuxEmulator.BOX64))!!.contains("through FEX"))
        assertTrue(reason(facts(direct = false))!!.contains("directly through FEX"))
        assertTrue(reason(facts(rootfs = false))!!.contains("root filesystem"))
    }

    @Test
    fun theDeviceNeedsTwelveGigabytesOfRamAndRoomForTheCache() {
        assertTrue(reason(facts(ram = 8 * gb))!!.contains("12 GB of RAM"))
        assertEquals(Support.Supported, EarthRules.support(facts(ram = 0)))   // unknown RAM does not block
        // not installed: 0.5 GB for the server + the cache + 1 GB to spare
        assertEquals(500L * 1024 * 1024 + 5 * gb + gb, EarthRules.requiredFreeBytes(5, false))
        assertEquals(5 * gb + gb, EarthRules.requiredFreeBytes(5, true))
        assertTrue(reason(facts(free = 3 * gb))!!.contains("of free storage"))
    }
}
