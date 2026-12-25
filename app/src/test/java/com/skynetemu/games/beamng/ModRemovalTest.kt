package com.skynetemu.games.beamng

import com.skynetemu.games.beamng.earth.EarthRules
import com.skynetemu.games.beamng.multiplayer.BeamMpRules
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** Removing a feature's mod from the game's user folder: exact paths only, everything else untouched, the same for either system. */
class ModRemovalTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(root: File, rel: String, text: String = "x") = File(root, rel).also { it.parentFile.mkdirs(); it.writeText(text) }

    private fun entry(path: String) = """{"active": true, "dirname": "${path.substringBeforeLast('/')}/", "filename": "${path.substringAfterLast('/')}", "fullpath": "$path"}"""
    private fun registry(vararg paths: String) =
        "{\n  \"header\": {\"version\": 1.1},\n  \"mods\": {\n" + paths.joinToString(",\n") { "    \"${it.trimEnd('/').substringAfterLast('/').lowercase()}\": ${entry(it)}" } + "\n  }\n}\n"

    /** A game folder as the app builds it: `current/mods` and `current/settings` are links into a shared game folder. */
    private fun layout(): Pair<File, File> {
        val shared = tmp.newFolder("game/userdata")
        val current = tmp.newFolder("private/current")
        Files.createSymbolicLink(File(current, "mods").toPath(), File(shared, "mods").also { it.mkdirs() }.toPath())
        Files.createSymbolicLink(File(current, "settings").toPath(), File(shared, "settings").also { it.mkdirs() }.toPath())
        return current to shared
    }

    @Test
    fun beamMpModAndItsRegistryEntryGoOtherModsAndSettingsStay() {
        val (current, shared) = layout()
        file(shared, "mods/multiplayer/beammp.zip"); file(shared, "mods/multiplayer/server_mod.zip")
        file(shared, "mods/repo/LakeFarsoe.zip"); file(shared, "mods/unpacked/downhill/info.json")
        file(shared, "settings/BeamMP/favorites.json"); file(shared, "settings/settings.json")
        val db = file(shared, "mods/db.json", registry("/mods/multiplayer/beammp.zip", "/mods/repo/LakeFarsoe.zip"))

        val report = ModRemoval.apply(current, BeamMpRules.FOOTPRINT)

        assertTrue(report.failed.isEmpty())
        assertFalse(File(shared, "mods/multiplayer").exists())               // empty folder removed with the files
        assertTrue(File(shared, "mods/repo/LakeFarsoe.zip").isFile)
        assertTrue(File(shared, "mods/unpacked/downhill/info.json").isFile)
        assertTrue(File(shared, "settings/BeamMP/favorites.json").isFile)    // the user's data stays
        assertTrue(File(shared, "settings/settings.json").isFile)
        assertEquals(listOf("lakefarsoe.zip"), JSONObject(db.readText()).getJSONObject("mods").keys().asSequence().toList())
        assertTrue(Files.isSymbolicLink(File(current, "mods").toPath()))     // the links themselves are never touched
    }

    @Test
    fun earthModTexturesAndTempGoOtherUnpackedModsStay() {
        val (current, shared) = layout()
        file(shared, "mods/unpacked/beamng_earth/levels/beamng_earth/tex.dds"); file(shared, "mods/unpacked/other_mod/info.json")
        file(current, "temp/beamngEarth/abc/tile.cdae"); file(current, "temp/beamngearth/terrain.ter"); file(current, "temp/other/keep.txt")
        file(current, "levels/beamng_earth/info.json"); file(current, "levels/other_level/info.json")
        file(shared, "settings/beamngearth_lastpos.json")
        file(shared, "mods/db.json", registry("/mods/unpacked/beamng_earth/", "/mods/unpacked/other_mod"))

        val report = ModRemoval.apply(current, EarthRules.FOOTPRINT)

        assertTrue(report.failed.isEmpty())
        assertFalse(File(shared, "mods/unpacked/beamng_earth").exists())
        assertFalse(File(current, "temp/beamngEarth").exists())
        assertFalse(File(current, "temp/beamngearth").exists())
        assertFalse(File(current, "levels/beamng_earth").exists())
        assertTrue(File(current, "levels/other_level/info.json").isFile)
        assertTrue(File(shared, "settings/beamngearth_lastpos.json").isFile)   // the mod's settings are the user's data
        assertTrue(File(shared, "mods/unpacked/other_mod/info.json").isFile)
        assertTrue(File(current, "temp/other/keep.txt").isFile)
        assertEquals(listOf("other_mod"), JSONObject(File(shared, "mods/db.json").readText()).getJSONObject("mods").keys().asSequence().toList())
    }

    @Test
    fun aSecondRemovalFindsNothing() {
        val (current, shared) = layout()
        file(shared, "mods/multiplayer/beammp.zip")
        assertFalse(ModRemoval.apply(current, BeamMpRules.FOOTPRINT).nothingHappened)
        assertTrue(ModRemoval.apply(current, BeamMpRules.FOOTPRINT).nothingHappened)
        assertTrue(ModRemoval.apply(current, EarthRules.FOOTPRINT).nothingHappened)
    }

    @Test
    fun aTargetThatIsALinkIsLeftAlone() {
        val (current, shared) = layout()
        val real = file(tmp.newFolder("elsewhere"), "keep.txt")
        Files.createSymbolicLink(File(shared, "mods/unpacked").also { it.mkdirs() }.toPath().resolve("beamng_earth"), real.parentFile.toPath())

        val report = ModRemoval.apply(current, EarthRules.FOOTPRINT)

        assertEquals(1, report.failed.size)
        assertTrue(report.failed[0].contains("link"))
        assertTrue(real.isFile)
    }

    @Test
    fun aRegistryThatDoesNotParseStaysAsItIsAndIsReported() {
        val (current, shared) = layout()
        file(shared, "mods/multiplayer/beammp.zip")
        val db = file(shared, "mods/db.json", "{ broken")

        val report = ModRemoval.apply(current, BeamMpRules.FOOTPRINT)

        assertFalse(File(shared, "mods/multiplayer/beammp.zip").exists())    // the files still go
        assertEquals("{ broken", db.readText())
        assertTrue(report.failed.single().startsWith("mods/db.json left unchanged"))
    }

    @Test
    fun aFolderThatDoesNotExistIsNotAnError() {
        assertTrue(ModRemoval.apply(File(tmp.root, "nothing/current"), BeamMpRules.FOOTPRINT).nothingHappened)
    }
}
