package com.skynetemu.core.api.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutableProbeTest {
    private data class Row(
        val label: String,
        val bytes: ByteArray?,
        val format: ExecutableFormat,
        val arch: CpuArchitecture = CpuArchitecture.UNKNOWN,
        val bits: Int = 0,
        val libc: LibcFlavor = LibcFlavor.NOT_ELF,
        val interpreter: String? = null,
        val subsystem: PeSubsystem = PeSubsystem.UNKNOWN,
    )

    private val rows = listOf(
        Row("PE x86 gui", H.pe(H.PE_X86), ExecutableFormat.PE, CpuArchitecture.X86, 32, subsystem = PeSubsystem.GUI),
        Row("PE x86-64 gui", H.pe(H.PE_X64), ExecutableFormat.PE, CpuArchitecture.X86_64, 64, subsystem = PeSubsystem.GUI),
        Row("PE x86-64 console", H.pe(H.PE_X64, subsystem = 3), ExecutableFormat.PE, CpuArchitecture.X86_64, 64, subsystem = PeSubsystem.CONSOLE),
        Row("PE ARM64", H.pe(H.PE_ARM64), ExecutableFormat.PE, CpuArchitecture.ARM64, 64, subsystem = PeSubsystem.GUI),
        Row("PE ARM64EC", H.pe(H.PE_ARM64EC), ExecutableFormat.PE, CpuArchitecture.ARM64EC, 64, subsystem = PeSubsystem.GUI),
        Row("PE ARM64X", H.pe(H.PE_ARM64X), ExecutableFormat.PE, CpuArchitecture.ARM64X, 64, subsystem = PeSubsystem.GUI),
        Row("PE native subsystem", H.pe(H.PE_X64, subsystem = 1), ExecutableFormat.PE, CpuArchitecture.X86_64, 64, subsystem = PeSubsystem.NATIVE),
        Row("PE other subsystem", H.pe(H.PE_X64, subsystem = 10), ExecutableFormat.PE, CpuArchitecture.X86_64, 64, subsystem = PeSubsystem.OTHER),
        Row("ELF x86-64 glibc", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64), ExecutableFormat.ELF, CpuArchitecture.X86_64, 64, LibcFlavor.GLIBC, H.GLIBC_LOADER_X64),
        Row("ELF aarch64 bionic", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), ExecutableFormat.ELF, CpuArchitecture.ARM64, 64, LibcFlavor.BIONIC, H.BIONIC_LOADER),
        Row("ELF aarch64 glibc", H.elf(H.ELF_AARCH64, 64, H.GLIBC_LOADER_ARM64), ExecutableFormat.ELF, CpuArchitecture.ARM64, 64, LibcFlavor.GLIBC, H.GLIBC_LOADER_ARM64),
        Row("ELF 32-bit x86 glibc", H.elf(H.ELF_X86, 32, H.GLIBC_LOADER_X86), ExecutableFormat.ELF, CpuArchitecture.X86, 32, LibcFlavor.GLIBC, H.GLIBC_LOADER_X86),
        Row("ELF musl", H.elf(H.ELF_X86_64, 64, "/lib/ld-musl-x86_64.so.1"), ExecutableFormat.ELF, CpuArchitecture.X86_64, 64, LibcFlavor.MUSL, "/lib/ld-musl-x86_64.so.1"),
        Row("ELF static", H.elf(H.ELF_X86_64, 64, null), ExecutableFormat.ELF, CpuArchitecture.X86_64, 64, LibcFlavor.STATIC),
        Row("ELF other interpreter", H.elf(H.ELF_X86_64, 64, "/opt/odd-loader"), ExecutableFormat.ELF, CpuArchitecture.X86_64, 64, LibcFlavor.UNKNOWN, "/opt/odd-loader"),
        Row("ELF big endian", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER, bigEndian = true), ExecutableFormat.ELF, CpuArchitecture.ARM64, 64, LibcFlavor.BIONIC, H.BIONIC_LOADER),
        Row("ELF unknown machine", H.elf(8, 64, null), ExecutableFormat.ELF, CpuArchitecture.UNKNOWN, 64, LibcFlavor.STATIC),
        Row("script", H.script(), ExecutableFormat.SCRIPT),
        Row("unknown text", H.text("hello"), ExecutableFormat.OTHER),
        Row("empty file", ByteArray(0), ExecutableFormat.OTHER),
        Row("missing file", null, ExecutableFormat.MISSING),
    )

    @Test
    fun everyRow() {
        for (r in rows) {
            val info = ExecutableProbe.parse(r.bytes, "file")
            assertEquals(r.label + " format", r.format, info.format)
            assertEquals(r.label + " architecture", r.arch, info.architecture)
            assertEquals(r.label + " bits", r.bits, info.bits)
            assertEquals(r.label + " libc", r.libc, info.libc)
            assertEquals(r.label + " interpreter", r.interpreter, info.interpreter)
            assertEquals(r.label + " subsystem", r.subsystem, info.subsystem)
        }
    }

    @Test
    fun scriptInterpreterIsTheFirstLine() {
        assertEquals("/usr/bin/env bash", ExecutableProbe.parse(H.script("/usr/bin/env bash"), "run").scriptInterpreter)
        assertNull(ExecutableProbe.parse(H.text("#!\n"), "run").scriptInterpreter)
    }

    @Test
    fun dllFlagMarksLibraries() {
        assertTrue(ExecutableProbe.parse(H.pe(H.PE_X64, dll = true), "a.dll").isLibrary)
        assertEquals(false, ExecutableProbe.parse(H.pe(H.PE_X64), "a.exe").isLibrary)
    }

    @Test
    fun damagedHeadersKeepUnknownFieldsAndSayWhy() {
        val damaged = listOf(
            "cut DOS header" to byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0),
            "lfanew in DOS header" to H.pe(H.PE_X64, lfanew = 16),
            "lfanew beyond the bytes" to H.pe(H.PE_X64, lfanew = 0x2000, size = 0x200),
            "x64 machine in PE32" to H.pe(H.PE_X64, pe32 = true),
        )
        for ((label, bytes) in damaged) {
            val info = ExecutableProbe.parse(bytes, "a.exe")
            assertEquals(label, ExecutableFormat.PE, info.format)
            assertEquals(label, CpuArchitecture.UNKNOWN, info.architecture)
            assertTrue("$label has a note", info.notes.isNotEmpty())
        }
        val cutElf = ExecutableProbe.parse(H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64).copyOf(30), "a")
        assertEquals(ExecutableFormat.ELF, cutElf.format)
        assertEquals(LibcFlavor.UNKNOWN, cutElf.libc)
    }

    @Test
    fun readsOnlyTheFirstHeaderBytes() {
        // A PE header placed beyond the bound is not found even when the bytes given are longer than the bound.
        val far = H.pe(H.PE_X64, lfanew = ExecutableProbe.HEADER_BYTES + 64, size = ExecutableProbe.HEADER_BYTES + 512)
        val info = ExecutableProbe.parse(far, "a.exe")
        assertEquals(CpuArchitecture.UNKNOWN, info.architecture)
        assertTrue(info.notes.single().contains("outside"))
    }

    @Test
    fun extensionIsLowerCaseWithoutDot() {
        assertEquals("exe", ExecutableProbe.parse(null, "BeamNG.drive.EXE").extension)
        assertEquals("", ExecutableProbe.parse(null, "run").extension)
        assertEquals("", ExecutableProbe.parse(null, ".hidden").extension)
    }

    @Test
    fun interpreterClassification() {
        assertEquals(LibcFlavor.BIONIC, ExecutableProbe.classifyInterpreter("/system/bin/linker"))
        assertEquals(LibcFlavor.BIONIC, ExecutableProbe.classifyInterpreter("/apex/com.android.runtime/bin/linker64"))
        assertEquals(LibcFlavor.GLIBC, ExecutableProbe.classifyInterpreter("/lib64/ld64.so.2"))
        assertEquals(LibcFlavor.UNKNOWN, ExecutableProbe.classifyInterpreter("/bin/sh"))
    }
}
