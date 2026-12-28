package com.skynetemu.games.ets2

import com.skynetemu.app.launch.linux.SteamBridgeInputs
import com.skynetemu.app.launch.linux.SteamBridgePlanner
import com.skynetemu.app.launch.linux.SteamBridgeVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** ETS2 lists /dev/input itself: on bionic FEX the app's controller folder stands in for it; a game without the flag gets nothing. */
class EuroTruckSimulator2BridgePlanTest {
    private val game = EuroTruckSimulator2Adapter.steamBridgeGame()
    private val names = listOf("libskypathmap_x64.so", "libskyplatform_x64.so", "libskysysv_x64.so", "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so")

    private fun inputs(variant: SteamBridgeVariant, inputProtocolV2: Boolean = true) = SteamBridgeInputs(
        variant = variant, game = game, command = listOf("/g/ETS2/bin/linux_x64/eurotrucks2"), overrides = emptyMap(), sessionEnv = emptyMap(),
        extraEnvText = null, assets = names.associateWith { "/a/$it" }, home = "/h", gameRoot = "/g/ETS2",
        executable = "/g/ETS2/bin/linux_x64/eurotrucks2", steam = "/h/.local/share/Steam", directory = "/f/linux-session/direct-fex", rt = "/rt",
        filesDir = "/f", imageFsRoot = "/i", sessionShmDir = "/shm", rootfsDir = "/rootfs", emulatorBinary = null, fexConfigJson = null,
        scoutPresent = emptySet(), realFilesInTheWay = emptySet(), sniper = emptyMap(),
        inputDir = "/f/imagefs/dev/input", inputProtocolV2 = inputProtocolV2,
    )

    @Test fun theControllerFolderStandsInForDevInputOnBionicFex() {
        val env = SteamBridgePlanner.plan(inputs(SteamBridgeVariant.FEX_BIONIC)).childEnvironment
        assertEquals("/f/imagefs/dev/input", env["SKY_PATHMAP_INPUT"])
        assertEquals("/f/imagefs/dev/input", env["SKY_INPUT_DIR"])
        assertEquals("2", env["SKY_INPUT_PROTOCOL"])
    }

    @Test fun theLegacyTransportIsNamedWhenTheBoundedOneIsOff() {
        assertEquals("1", SteamBridgePlanner.plan(inputs(SteamBridgeVariant.FEX_BIONIC, inputProtocolV2 = false)).childEnvironment["SKY_INPUT_PROTOCOL"])
    }

    @Test fun otherVariantsAreLeftAlone() {
        val env = SteamBridgePlanner.plan(inputs(SteamBridgeVariant.BOX64_BIONIC)).childEnvironment
        assertFalse(env.containsKey("SKY_PATHMAP_INPUT"))
        assertFalse(env.containsKey("SKY_INPUT_DIR"))
    }
}
