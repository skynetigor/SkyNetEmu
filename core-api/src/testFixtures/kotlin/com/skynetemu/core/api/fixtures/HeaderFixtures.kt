package com.skynetemu.core.api.fixtures

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Builds tiny synthetic executable headers (a few dozen to a few hundred bytes) for tests, so no binary file is committed.
 * Shared as a source folder by the `:core-api`, `:core` and `:app` unit tests (see their build files).
 */
object HeaderFixtures {
    const val PE_X86 = 0x014c
    const val PE_X64 = 0x8664
    const val PE_ARM64 = 0xaa64
    const val PE_ARM64EC = 0xa641
    const val PE_ARM64X = 0xa64e
    const val ELF_X86 = 3
    const val ELF_X86_64 = 62
    const val ELF_AARCH64 = 183

    /** A DOS header, a PE header at offset 0x80 and an optional header of the right size (PE32 for x86, otherwise PE32+). */
    fun pe(machine: Int, subsystem: Int = 2, dll: Boolean = false, pe32: Boolean = machine == PE_X86, lfanew: Int = 0x80, size: Int = 0x200): ByteArray {
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 'M'.code.toByte()).put(1, 'Z'.code.toByte())
        b.putInt(60, lfanew)
        if (lfanew + 24 + 112 > size) return b.array().copyOf(size)
        b.put(lfanew, 'P'.code.toByte()).put(lfanew + 1, 'E'.code.toByte())
        b.putShort(lfanew + 4, machine.toShort())
        val optionalSize = if (pe32) 224 else 240
        b.putShort(lfanew + 20, optionalSize.toShort())
        b.putShort(lfanew + 22, (0x0002 or (if (dll) 0x2000 else 0)).toShort())
        b.putShort(lfanew + 24, (if (pe32) 0x10b else 0x20b).toShort())
        b.putShort(lfanew + 24 + 68, subsystem.toShort())
        return b.array()
    }

    /**
     * An ELF header with one PT_INTERP program header and the interpreter string after it (omitted when [interpreter] is null:
     * then there are no program headers, as in a static image).
     */
    fun elf(machine: Int, bits: Int = 64, interpreter: String? = null, bigEndian: Boolean = false): ByteArray {
        val order = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val headerSize = if (bits == 64) 64 else 52
        val entrySize = if (bits == 64) 56 else 32
        val interp = interpreter?.toByteArray(Charsets.UTF_8)?.plus(0)
        val total = headerSize + (if (interp != null) entrySize + interp.size else 0)
        val b = ByteBuffer.allocate(total).order(order)
        b.put(0, 0x7f).put(1, 'E'.code.toByte()).put(2, 'L'.code.toByte()).put(3, 'F'.code.toByte())
        b.put(4, if (bits == 64) 2 else 1).put(5, if (bigEndian) 2 else 1).put(6, 1)
        b.putShort(16, 2) // ET_EXEC
        b.putShort(18, machine.toShort())
        if (interp != null) {
            if (bits == 64) {
                b.putLong(0x20, headerSize.toLong())
                b.putShort(0x36, entrySize.toShort())
                b.putShort(0x38, 1)
                val e = headerSize
                b.putInt(e, 3)
                b.putLong(e + 8, (headerSize + entrySize).toLong())
                b.putLong(e + 32, interp.size.toLong())
            } else {
                b.putInt(0x1c, headerSize)
                b.putShort(0x2a, entrySize.toShort())
                b.putShort(0x2c, 1)
                val e = headerSize
                b.putInt(e, 3)
                b.putInt(e + 4, headerSize + entrySize)
                b.putInt(e + 16, interp.size)
            }
            for (i in interp.indices) b.put(headerSize + entrySize + i, interp[i])
        }
        return b.array()
    }

    fun script(line: String = "/bin/bash"): ByteArray = "#!$line\necho hi\n".toByteArray(Charsets.UTF_8)

    fun text(content: String): ByteArray = content.toByteArray(Charsets.UTF_8)

    const val BIONIC_LOADER = "/system/bin/linker64"
    const val GLIBC_LOADER_ARM64 = "/lib/ld-linux-aarch64.so.1"
    const val GLIBC_LOADER_X64 = "/lib64/ld-linux-x86-64.so.2"
    const val GLIBC_LOADER_X86 = "/lib/ld-linux.so.2"
}
