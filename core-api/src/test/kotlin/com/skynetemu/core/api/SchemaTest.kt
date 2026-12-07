package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SchemaTest {
    /** A toy codec: "v1:<text>". Shows the contract: write the current version, refuse versions it cannot read. */
    private object ToyCodec : SchemaCodec<String> {
        override val version = SchemaVersion.CURRENT
        override fun write(value: String) = "v$version:$value"
        override fun read(text: String): String {
            val head = text.substringBefore(':', missingDelimiterValue = "")
            val found = head.removePrefix("v").toIntOrNull() ?: throw SchemaException("no version in '$text'")
            if (found != version) throw UnsupportedSchemaVersionException(found, setOf(version))
            return text.substringAfter(':')
        }
    }

    @Test
    fun versionOneIsTheCurrentVersion() {
        assertEquals(1, SchemaVersion.V1)
        assertEquals(SchemaVersion.V1, SchemaVersion.CURRENT)
    }

    @Test
    fun roundTrip() {
        assertEquals("hello", ToyCodec.read(ToyCodec.write("hello")))
    }

    @Test
    fun otherVersionsAreRefusedWithTheFoundVersion() {
        val e = assertThrows(UnsupportedSchemaVersionException::class.java) { ToyCodec.read("v2:x") }
        assertEquals(2, e.found)
        assertEquals(setOf(1), e.supported)
        assertThrows(SchemaException::class.java) { ToyCodec.read("garbage") }
    }
}
