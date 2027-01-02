package com.winlator.cmod.core

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The libraries an x86, 32-bit or 64-bit, ELF file says it needs (its DT_NEEDED entries). Reads the headers and names only, so a big library costs no more than a small one. */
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

    private val NAME = Regex("lib[A-Za-z0-9_+.-]{1,60}\\.so(\\.[0-9]{1,4}){1,3}")
    private const val LARGEST_READ = 32L shl 20

    /** The versioned library names that stand anywhere in the file: those it may load while it runs are among them. */
    @JvmStatic
    fun named(file: File): Set<String> = try {
        if (file.length() > LARGEST_READ) emptySet() else NAME.findAll(file.readText(Charsets.ISO_8859_1)).map { it.value }.toSet()
    } catch (e: IOException) {
        emptySet()
    }

    private fun ByteBuffer.word(at: Int): Long = getInt(at).toLong() and 0xffffffffL

    private fun read(input: RandomAccessFile): List<String> {
        val header = input.bytes(0, 52)
        val wide = header.get(4).toInt() == 2
        if (header.getInt(0) != 0x464c457f || (!wide && header.get(4).toInt() != 1) || header.get(5).toInt() != 1) return emptyList()
        val table = if (wide) header.getLong(32) else header.word(28)
        val counts = input.bytes(if (wide) 54 else 42, 4)
        val size = counts.getShort(0).toInt() and 0xffff
        val count = counts.getShort(2).toInt() and 0xffff
        if (size < (if (wide) 56 else 32) || count == 0 || count > 256) return emptyList()
        val rows = input.bytes(table, size * count)
        fun segments(type: Int) = (0 until count).map { it * size }.filter { rows.getInt(it) == type }.map {
            if (wide) Segment(rows.getLong(it + 8), rows.getLong(it + 16), rows.getLong(it + 32))
            else Segment(rows.word(it + 4), rows.word(it + 8), rows.word(it + 16))
        }

        val dynamic = segments(DYNAMIC).firstOrNull() ?: return emptyList()
        val entries = input.bytes(dynamic.offset, dynamic.length.coerceIn(0, 1L shl 16).toInt())
        val names = ArrayList<Long>()
        var strings = -1L
        var stringsSize = 0L
        var at = 0
        val step = if (wide) 16 else 8
        while (at + step <= entries.limit()) {
            val tag = if (wide) entries.getLong(at) else entries.word(at)
            if (tag == 0L) break
            val value = if (wide) entries.getLong(at + 8) else entries.word(at + 4)
            when (tag) {
                DT_NEEDED -> names.add(value)
                DT_STRTAB -> strings = value
                DT_STRSZ -> stringsSize = value
            }
            at += step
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
