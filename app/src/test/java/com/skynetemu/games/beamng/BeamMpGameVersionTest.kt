package com.skynetemu.games.beamng

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeamMpGameVersionTest {
    @Test
    fun everyPatchLevelOf041IsAccepted() {
        for (v in listOf("0.41", "0.41.0.0", "0.41.1.0", "0.41.2.3", " 0.41.0.0\n")) assertTrue(v, BeamMpGameVersion.accepts(v))
        assertNull(BeamMpGameVersion.unsupportedReason("0.41.5.0"))
    }

    @Test
    fun otherMinorVersionsAreNot() {
        for (v in listOf("0.40.6.0", "0.39.4", "0.410.0", "0.4", "1.41.0", "", "0.42.0.0")) assertFalse(v, BeamMpGameVersion.accepts(v))
    }

    @Test
    fun reasonsNameTheVersionAndWhatToDo() {
        assertTrue(BeamMpGameVersion.unsupportedReason("0.40.6.0")!!.contains("Update the game"))
        assertTrue(BeamMpGameVersion.unsupportedReason("0.42.0.0")!!.contains("not support BeamNG 0.42.0.0 yet"))
        assertTrue(BeamMpGameVersion.unsupportedReason("abc")!!.contains("could not be understood"))
        assertEquals("0.41.x", BeamMpGameVersion.LABEL)
    }
}

class EarthGameVersionTest {
    @Test
    fun accepts040And041AtAnyPatchLevel() {
        for (v in listOf("0.40.6.0", "0.40.5", "0.41.0.0", "0.41.2.1", "0.40")) assertTrue(v, EarthGameVersion.accepts(v))
        assertNull(EarthGameVersion.unsupportedReason("0.41.0.0"))
    }

    @Test
    fun rejectsTheRestWithAReason() {
        for (v in listOf("0.39.4", "0.42.0.0", "0.410.0", "", "x")) assertFalse(v, EarthGameVersion.accepts(v))
        assertTrue(EarthGameVersion.unsupportedReason("0.39.4")!!.contains("Update the game"))
        assertTrue(EarthGameVersion.unsupportedReason("0.42.0.0")!!.contains("not support BeamNG 0.42.0.0 yet"))
        assertTrue(EarthGameVersion.unsupportedReason("x")!!.contains("could not be understood"))
    }
}
