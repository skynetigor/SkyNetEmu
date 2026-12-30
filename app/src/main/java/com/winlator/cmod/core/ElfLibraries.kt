package com.winlator.cmod.core

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The libraries a 64-bit ELF file says it needs (its DT_NEEDED entries). Reads the headers and names only, so a big library costs no more than a small one. */
object ElfLibraries {
    private const val LOAD = 1
    private const val DYNAMIC = 2
    private const val DT_NEEDED = 1L
    private const val DT_STRTAB = 5L
    private const val DT_STRSZ = 10L

    private class Segment(val offset: Long, val address: Long, val length: Long)

    @JvmStatic
    fun needed(file: File): List<String> = try {
        RandomAccessFile(file, "r").use(::read)
    } catch (e: IOException) {
        emptyList()
    }

    private fun read(input: RandomAccessFile): List<String> {
        val header = input.bytes(0, 64)
        if (header.getInt(0) != 0x464c457f || header.get(4).toInt() != 2 || header.get(5).toInt() != 1) return emptyList()
        val table = header.getLong(32)
        val size = header.getShort(54).toInt() and 0xffff
        val count = header.getShort(56).toInt() and 0xffff
        if (size < 56 || count == 0 || count > 256) return emptyList()
        val rows = input.bytes(table, size * count)
        fun segments(type: Int) = (0 until count).filter { rows.getInt(it * size) == type }
            .map { Segment(rows.getLong(it * size + 8), rows.getLong(it * size + 16), rows.getLong(it * size + 32)) }

        val dynamic = segments(DYNAMIC).firstOrNull() ?: return emptyList()
        val entries = input.bytes(dynamic.offset, dynamic.length.coerceIn(0, 1L shl 16).toInt())
        val names = ArrayList<Long>()
        var strings = -1L
        var stringsSize = 0L
        var at = 0
        while (at + 16 <= entries.limit() && entries.getLong(at) != 0L) {
            val value = entries.getLong(at + 8)
            when (entries.getLong(at)) {
                DT_NEEDED -> names.add(value)
                DT_STRTAB -> strings = value
                DT_STRSZ -> stringsSize = value
            }
            at += 16
        }
        val home = segments(LOAD).firstOrNull { strings >= it.address && strings < it.address + it.length } ?: return emptyList()
        val start = strings - home.address + home.offset
        return names.filter { it in 0 until stringsSize }.map { name ->
            val text = input.bytes(start + name, minOf(256L, stringsSize - name).toInt())
            val end = (0 until text.limit()).firstOrNull { text.get(it).toInt() == 0 } ?: text.limit()
            String(text.array(), 0, end, Charsets.ISO_8859_1)
        }.filter { it.isNotEmpty() }
    }

    private fun RandomAccessFile.bytes(offset: Long, length: Int): ByteBuffer {
        if (offset < 0 || offset + length > length()) throw EOFException()
        seek(offset)
        return ByteBuffer.wrap(ByteArray(length).also { readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
    }
}
