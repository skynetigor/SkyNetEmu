package com.skynetemu.games.beamng

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The edit of the game's `mods/db.json`: only the named entries go, every other byte stays. */
class ModRegistryTest {
    private fun entry(path: String, extra: String = "") =
        """{
      "active": true,
      "dirname": "${path.substringBeforeLast('/')}/",
      "filename": "${path.substringAfterLast('/')}",
      "fullpath": "$path",
      "modData": {"note": "braces { } and \"quotes\" and a path /mods/multiplayer/ inside a string"$extra},
      "modname": "x"
    }"""

    private fun db(vararg entries: Pair<String, String>) =
        "{\n  \"header\": {\"version\": 1.1},\n  \"mods\": {\n    " +
            entries.joinToString(",\n    ") { "\"${it.first}\": ${it.second}" } + "\n  }\n}\n"

    private val beammp = "beammp" to entry("/mods/multiplayer/beammp.zip")
    private val other = "lakefarsoe" to entry("/mods/repo/LakeFarsoe.zip")
    private val unpacked = "downhill" to entry("/mods/unpacked/downhill_destruction")
    private val earth = "beamng_earth" to entry("/mods/unpacked/beamng_earth")

    private val inMultiplayer: (String, String) -> Boolean = { _, path -> path.startsWith("/mods/multiplayer/") }

    @Test
    fun anEntryIsCutOutAndEveryOtherByteStays() {
        val text = db(other, beammp, unpacked)
        val result = ModRegistry.withoutEntries(text, inMultiplayer) as ModRegistry.Result.Changed
        assertEquals(listOf("beammp"), result.removed)
        assertEquals(db(other, unpacked), result.text)
        assertTrue(JSONObject(result.text).getJSONObject("mods").length() == 2)
    }

    @Test
    fun theFirstTheLastAndTheOnlyEntryCanGo() {
        assertEquals(db(other), (ModRegistry.withoutEntries(db(beammp, other), inMultiplayer) as ModRegistry.Result.Changed).text)
        assertEquals(db(other), (ModRegistry.withoutEntries(db(other, beammp), inMultiplayer) as ModRegistry.Result.Changed).text)
        val alone = (ModRegistry.withoutEntries(db(beammp), inMultiplayer) as ModRegistry.Result.Changed).text
        assertEquals(0, JSONObject(alone).getJSONObject("mods").length())
        assertEquals(1.1, JSONObject(alone).getJSONObject("header").getDouble("version"), 0.0)
    }

    @Test
    fun severalEntriesAndANameMatchGoTogether() {
        val text = db(beammp, other, earth)
        val result = ModRegistry.withoutEntries(text) { key, path -> path.startsWith("/mods/multiplayer/") || key == "beamng_earth" } as ModRegistry.Result.Changed
        assertEquals(listOf("beammp", "beamng_earth"), result.removed)
        assertEquals(db(other), result.text)
    }

    @Test
    fun aStringThatMentionsTheFeatureIsNotAnEntry() {
        // the other entries' modData contains the text "/mods/multiplayer/": only an entry's own path counts
        assertTrue(ModRegistry.withoutEntries(db(other, unpacked), inMultiplayer) === ModRegistry.Result.Unchanged)
    }

    @Test
    fun anEntryWithoutFullpathIsMatchedByItsFolderAndFileName() {
        val text = db("m" to """{"active": true, "dirname": "/mods/multiplayer/", "filename": "BeamMP.zip"}""", other)
        val result = ModRegistry.withoutEntries(text, inMultiplayer) as ModRegistry.Result.Changed
        assertEquals(db(other), result.text)
    }

    @Test
    fun aFileThatIsNotARegistryIsNeverChanged() {
        assertTrue(ModRegistry.withoutEntries("not json", inMultiplayer) is ModRegistry.Result.Unreadable)
        assertTrue(ModRegistry.withoutEntries("{\"mods\": {\"a\": {\"fullpath\": \"/mods/multiplayer/a.zip\"", inMultiplayer) is ModRegistry.Result.Unreadable)
        assertTrue(ModRegistry.withoutEntries("{\"header\": {}}", inMultiplayer) === ModRegistry.Result.Unchanged)
        assertTrue(ModRegistry.withoutEntries("{\"mods\": {}}", inMultiplayer) === ModRegistry.Result.Unchanged)
    }
}
