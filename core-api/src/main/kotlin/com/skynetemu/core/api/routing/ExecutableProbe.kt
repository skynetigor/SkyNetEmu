package com.skynetemu.core.api.routing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure header parser: classifies a picked file from its first [HEADER_BYTES] bytes. No I/O; the caller reads the bytes
 * (the `:core` reader does it with bounded reads) and passes the location facts it knows.
 *
 * Rules, all bounded by the bytes given:
 * - `MZ` starts a PE image: machine, PE32 or PE32+, DLL flag and subsystem are read when the headers lie inside the bytes;
 * - `\x7fELF` starts an ELF image: class, machine and, from the program headers, the interpreter and with it the C library;
 * - `#!` starts a script;
 * - anything else readable is [ExecutableFormat.OTHER]; null bytes mean the file is missing.
 *
 * A field that cannot be read stays at its "unknown" value and a note says why.
 */
object ExecutableProbe {
    /** How many bytes of a file the probe looks at; readers should not read more. */
    const val HEADER_BYTES = 4096

    private const val MAX_PROGRAM_HEADERS = 64
    private const val MAX_INTERPRETER = 256
    private val glibcLoader = Regex("^ld(-.*|64)\\.so.*")

    /** The result for a file that is not there or cannot be read. */
    fun missing(fileName: String, location: LocationFacts = LocationFacts(), note: String = "file not found"): ExecutableInfo =
        ExecutableInfo(fileName = fileName, format = ExecutableFormat.MISSING, location = location, notes = listOf(note))

    /**
     * @param bytes the first bytes of the file (at most [HEADER_BYTES] are looked at), or null when it is missing
     * @param fileName the file's name, kept for rules that look at the extension
     */
    fun parse(bytes: ByteArray?, fileName: String, location: LocationFacts = LocationFacts()): ExecutableInfo {
        if (bytes == null) return missing(fileName, location)
        val data = if (bytes.size > HEADER_BYTES) bytes.copyOf(HEADER_BYTES) else bytes
        return when {
            data.size >= 2 && data[0] == 'M'.code.toByte() && data[1] == 'Z'.code.toByte() -> pe(data, fileName, location)
            data.size >= 4 && data[0] == 0x7f.toByte() && data[1] == 'E'.code.toByte() &&
                data[2] == 'L'.code.toByte() && data[3] == 'F'.code.toByte() -> elf(data, fileName, location)
            data.size >= 2 && data[0] == '#'.code.toByte() && data[1] == '!'.code.toByte() -> script(data, fileName, location)
            else -> ExecutableInfo(fileName = fileName, format = ExecutableFormat.OTHER, location = location)
        }
    }

    private fun pe(data: ByteArray, fileName: String, location: LocationFacts): ExecutableInfo {
        val notes = ArrayList<String>()
        fun unreadable(why: String) = ExecutableInfo(
            fileName = fileName, format = ExecutableFormat.PE, location = location, notes = notes + why,
        )
        if (data.size < 64) return unreadable("DOS header is cut off")
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val offset = buf.getInt(60).toLong() and 0xffffffffL
        if (offset < 64) return unreadable("e_lfanew $offset points into the DOS header")
        if (offset + 26 > data.size) return unreadable("PE header at $offset is outside the first ${data.size} bytes")
        val at = offset.toInt()
        if (data[at] != 'P'.code.toByte() || data[at + 1] != 'E'.code.toByte() || data[at + 2] != 0.toByte() || data[at + 3] != 0.toByte()) {
            return unreadable("no PE signature at $offset")
        }
        val machine = buf.getShort(at + 4).toInt() and 0xffff
        val characteristics = buf.getShort(at + 22).toInt() and 0xffff
        val optionalSize = buf.getShort(at + 20).toInt() and 0xffff
        val magic = buf.getShort(at + 24).toInt() and 0xffff
        val bits = when (magic) {
            0x10b -> 32
            0x20b -> 64
            else -> return unreadable("optional header magic 0x${magic.toString(16)}")
        }
        if (optionalSize < (if (bits == 32) 96 else 112)) return unreadable("optional header is only $optionalSize bytes")
        val architecture = when (machine) {
            0x014c -> CpuArchitecture.X86
            0x8664 -> CpuArchitecture.X86_64
            0xaa64 -> CpuArchitecture.ARM64
            0xa641 -> CpuArchitecture.ARM64EC
            0xa64e -> CpuArchitecture.ARM64X
            else -> CpuArchitecture.UNKNOWN
        }
        if (architecture == CpuArchitecture.UNKNOWN) notes += "machine 0x${machine.toString(16)} is not known"
        // x86 images must be PE32, every other known machine PE32+; a mismatch is a damaged header.
        val consistent = (architecture == CpuArchitecture.X86) == (bits == 32)
        if (architecture != CpuArchitecture.UNKNOWN && !consistent) notes += "machine and optional header magic disagree"
        var subsystem = PeSubsystem.UNKNOWN
        if (at + 24 + 70 <= data.size) {
            subsystem = when (buf.getShort(at + 24 + 68).toInt() and 0xffff) {
                1 -> PeSubsystem.NATIVE
                2 -> PeSubsystem.GUI
                3 -> PeSubsystem.CONSOLE
                else -> PeSubsystem.OTHER
            }
        } else {
            notes += "subsystem is outside the first ${data.size} bytes"
        }
        return ExecutableInfo(
            fileName = fileName,
            format = ExecutableFormat.PE,
            architecture = if (consistent) architecture else CpuArchitecture.UNKNOWN,
            bits = bits,
            subsystem = subsystem,
            isLibrary = characteristics and 0x2000 != 0,
            location = location,
            notes = notes,
        )
    }

    private fun elf(data: ByteArray, fileName: String, location: LocationFacts): ExecutableInfo {
        val notes = ArrayList<String>()
        fun partial(bits: Int = 0, arch: CpuArchitecture = CpuArchitecture.UNKNOWN, why: String) = ExecutableInfo(
            fileName = fileName, format = ExecutableFormat.ELF, architecture = arch, bits = bits,
            libc = LibcFlavor.UNKNOWN, location = location, notes = notes + why,
        )
        if (data.size < 20) return partial(why = "ELF header is cut off")
        val bits = when (data[4].toInt()) {
            1 -> 32
            2 -> 64
            else -> return partial(why = "ELF class ${data[4]} is not known")
        }
        val order = when (data[5].toInt()) {
            1 -> ByteOrder.LITTLE_ENDIAN
            2 -> ByteOrder.BIG_ENDIAN
            else -> return partial(bits = bits, why = "ELF data encoding ${data[5]} is not known")
        }
        val buf = ByteBuffer.wrap(data).order(order)
        val machine = buf.getShort(18).toInt() and 0xffff
        val architecture = when (machine) {
            3 -> CpuArchitecture.X86
            62 -> CpuArchitecture.X86_64
            183 -> CpuArchitecture.ARM64
            else -> CpuArchitecture.UNKNOWN
        }
        if (architecture == CpuArchitecture.UNKNOWN) notes += "ELF machine $machine is not known"
        val phoff: Long
        val phentsize: Int
        val phnum: Int
        if (bits == 64) {
            if (data.size < 64) return partial(bits, architecture, "64-bit ELF header is cut off")
            phoff = buf.getLong(0x20)
            phentsize = buf.getShort(0x36).toInt() and 0xffff
            phnum = buf.getShort(0x38).toInt() and 0xffff
        } else {
            if (data.size < 52) return partial(bits, architecture, "32-bit ELF header is cut off")
            phoff = buf.getInt(0x1c).toLong() and 0xffffffffL
            phentsize = buf.getShort(0x2a).toInt() and 0xffff
            phnum = buf.getShort(0x2c).toInt() and 0xffff
        }
        val minEntry = if (bits == 64) 56 else 32
        var interpreter: String? = null
        var complete = true
        if (phnum > 0 && phentsize >= minEntry) {
            for (i in 0 until minOf(phnum, MAX_PROGRAM_HEADERS)) {
                val entry = phoff + i.toLong() * phentsize
                if (entry < 0 || entry + minEntry > data.size) { complete = false; break }
                val e = entry.toInt()
                if (buf.getInt(e) != 3) continue // PT_INTERP
                val offset = if (bits == 64) buf.getLong(e + 8) else buf.getInt(e + 4).toLong() and 0xffffffffL
                val size = if (bits == 64) buf.getLong(e + 32) else buf.getInt(e + 16).toLong() and 0xffffffffL
                if (size < 2 || size > MAX_INTERPRETER) { notes += "PT_INTERP size $size is not usable"; complete = false; break }
                if (offset < 0 || offset + size > data.size) { complete = false; break }
                interpreter = String(data, offset.toInt(), (size - 1).toInt(), StandardCharsets.UTF_8)
                break
            }
        } else if (phnum > 0) {
            notes += "program header entry size $phentsize is too small"
            complete = false
        }
        val libc = when {
            interpreter != null -> classifyInterpreter(interpreter)
            complete -> LibcFlavor.STATIC
            else -> LibcFlavor.UNKNOWN
        }
        if (interpreter == null && !complete) notes += "program headers or interpreter are outside the first ${data.size} bytes"
        return ExecutableInfo(
            fileName = fileName, format = ExecutableFormat.ELF, architecture = architecture, bits = bits,
            interpreter = interpreter, libc = libc, location = location, notes = notes,
        )
    }

    /** Which C library a program interpreter path belongs to; public for rules and tests that only have the path. */
    fun classifyInterpreter(path: String): LibcFlavor {
        val name = path.substringAfterLast('/')
        return when {
            path.startsWith("/system/bin/linker") || (path.startsWith("/apex/") && name.startsWith("linker")) -> LibcFlavor.BIONIC
            name.contains("ld-musl") -> LibcFlavor.MUSL
            glibcLoader.matches(name) -> LibcFlavor.GLIBC
            else -> LibcFlavor.UNKNOWN
        }
    }

    private fun script(data: ByteArray, fileName: String, location: LocationFacts): ExecutableInfo {
        var end = 2
        while (end < data.size && end < 2 + MAX_INTERPRETER && data[end] != '\n'.code.toByte() && data[end] != '\r'.code.toByte()) end++
        val line = String(data, 2, end - 2, StandardCharsets.UTF_8).trim()
        return ExecutableInfo(
            fileName = fileName, format = ExecutableFormat.SCRIPT, scriptInterpreter = line.ifEmpty { null }, location = location,
        )
    }
}
