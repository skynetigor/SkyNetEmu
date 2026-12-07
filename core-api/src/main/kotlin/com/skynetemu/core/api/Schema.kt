package com.skynetemu.core.api

/**
 * Versions of the persisted formats. The 0.3 formats start at [V1] with no legacy codecs (clean break from 0.2.x); a
 * later 0.3.x must read what an earlier 0.3.x wrote, so a format change means a new version and a reader for the old one.
 */
object SchemaVersion {
    const val V1 = 1

    /** The version every codec writes today. */
    const val CURRENT = V1
}

/** A stored document that cannot be read. */
open class SchemaException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The stored version is not one this codec reads (newer than the app, or older with no reader). */
class UnsupportedSchemaVersionException(val found: Int, val supported: Set<Int>) :
    SchemaException("schema version $found is not supported (supported: ${supported.sorted()})")

/**
 * Reads and writes one persisted type as text. The text format (JSON for containers and shortcuts) is the implementation's
 * business; `:core-api` does no I/O. [version] is the version [write] produces; [read] throws [SchemaException] for a
 * document it cannot read, including [UnsupportedSchemaVersionException].
 */
interface SchemaCodec<T> {
    val version: Int
    fun read(text: String): T
    fun write(value: T): String
}
