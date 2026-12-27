package com.winlator.cmod.linux

import org.junit.Assert.assertEquals
import org.junit.Test

class SteamGamePlatformTest {
    private fun depot(id: Long, os: String, dlc: Long = 0, shared: Long = 0) =
        SteamAppInfo.Depot(id, os, "", dlc, shared, emptyMap())

    private fun manifest(vararg ids: Long) =
        "\"AppState\"\n{\n\t\"appid\"\t\t\"1\"\n\t\"InstalledDepots\"\n\t{\n" +
            ids.joinToString("") { "\t\t\"$it\"\n\t\t{\n\t\t\t\"manifest\"\t\t\"7\"\n\t\t\t\"size\"\t\t\"9\"\n\t\t}\n" } + "\t}\n\t\"UserConfig\"\n\t{\n\t\t\"language\"\t\t\"english\"\n\t}\n}\n"

    @Test
    fun theDepotsAreReadFromTheRealManifestOfDetroit() {
        val text = javaClass.getResourceAsStream("/steam/appmanifest_1222140-detroit.acf")!!.readBytes().toString(Charsets.UTF_8)
        assertEquals(setOf(1222141L), SteamGamePlatform.installedDepots(text))
    }

    @Test
    fun onlyTheDepotsOfInstalledDepotsAreRead() {
        assertEquals(setOf(5L, 6L), SteamGamePlatform.installedDepots(manifest(5, 6)))
        assertEquals(emptySet<Long>(), SteamGamePlatform.installedDepots("\"AppState\"\n{\n\t\"InstalledDepots\"\n\t{\n\t}\n}\n"))
        assertEquals(emptySet<Long>(), SteamGamePlatform.installedDepots("\"AppState\"\n{\n\t\"appid\"\t\"1\"\n}\n"))
        assertEquals(emptySet<Long>(), SteamGamePlatform.installedDepots(null))
        // a number that is a value, not a section, is not a depot
        assertEquals(setOf(7L), SteamGamePlatform.installedDepots("\"AppState\"\n{\n\t\"InstalledDepots\"\n\t{\n\t\t\"7\"\n\t\t{\n\t\t\t\"size\"\t\"123\"\n\t\t}\n\t}\n}\n"))
    }

    @Test
    fun aGameWhoseInstalledDepotsAreAllForWindowsIsAWindowsGame() {
        val depots = listOf(depot(10, "windows"), depot(11, "linux"), depot(12, "macos"))
        assertEquals(SteamGamePlatform.Platform.WINDOWS, SteamGamePlatform.classify(setOf(10L), depots))
        assertEquals(SteamGamePlatform.Platform.WINDOWS, SteamGamePlatform.classify(setOf(10L), listOf(depot(10, "windows"))))
    }

    @Test
    fun aLinuxDepotOrADepotForEveryPlatformMakesItALinuxGame() {
        val depots = listOf(depot(10, "windows"), depot(11, "linux"), depot(12, ""))
        assertEquals(SteamGamePlatform.Platform.LINUX, SteamGamePlatform.classify(setOf(11L), depots))
        assertEquals(SteamGamePlatform.Platform.LINUX, SteamGamePlatform.classify(setOf(12L), depots))
        // both on disk: the Linux files are there
        assertEquals(SteamGamePlatform.Platform.LINUX, SteamGamePlatform.classify(setOf(10L, 11L), depots))
        assertEquals(SteamGamePlatform.Platform.LINUX, SteamGamePlatform.classify(setOf(10L), listOf(depot(10, "windows,linux"))))
    }

    @Test
    fun sharedAndDlcDepotsSayNothingAboutTheGame() {
        val depots = listOf(depot(10, "windows"), depot(20, "linux", shared = 228990), depot(21, "", dlc = 99))
        assertEquals(SteamGamePlatform.Platform.WINDOWS, SteamGamePlatform.classify(setOf(10L, 20L, 21L), depots))
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.classify(setOf(20L, 21L), depots))
    }

    @Test
    fun theAppsOwnRecordInTheManifestIsTrustedWithoutTheClientsAppInfo() {
        val text = "\"AppState\"\n{\n\t\"appid\"\t\t\"1\"\n\t\"SkyNetPlatform\"\t\t\"windows\"\n}\n"
        assertEquals(SteamGamePlatform.Platform.WINDOWS, SteamGamePlatform.detect(text, null, 1))
        assertEquals(SteamGamePlatform.Platform.LINUX, SteamGamePlatform.detect(text.replace("windows", "linux"), null, 1))
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.recorded(text.replace("windows", "plan9")))
    }

    @Test
    fun whenNothingCanBeToldTheAnswerIsUnknown() {
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.classify(emptySet(), listOf(depot(10, "windows"))))
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.classify(setOf(10L), emptyList()))
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.classify(setOf(99L), listOf(depot(10, "windows"))))
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.classify(setOf(10L), listOf(depot(10, "macos"))))
        assertEquals(SteamGamePlatform.Platform.UNKNOWN, SteamGamePlatform.detect(manifest(10), null, 1))
    }
}
