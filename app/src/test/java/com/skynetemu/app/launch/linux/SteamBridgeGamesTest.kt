package com.skynetemu.app.launch.linux

import com.winlator.cmod.core.ElfLibraries
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A Steam game without an adapter, described from its files. */
class SteamBridgeGamesTest {
    @get:Rule val temp = TemporaryFolder()

    /** An x86-64 ELF file (or, with [machine] 3, a 32-bit one) that needs [libraries]. The addresses differ from the file offsets, as in real ones. */
    private fun elf(file: File, vararg libraries: String, machine: Int = 62) {
        file.parentFile!!.mkdirs()
        val names = StringBuilder("\u0000")
        val at = libraries.map { name -> names.length.also { names.append(name).append('\u0000') } }
        val dynamicAt = 64 + 2 * 56
        val dynamicSize = (libraries.size + 3) * 16
        val stringsAt = dynamicAt + dynamicSize
        val size = stringsAt + names.length
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0, 0x464c457f).put(4, (if (machine == 3) 1 else 2).toByte()).put(5, 1).putShort(18, machine.toShort())
        b.putLong(32, 64).putShort(54, 56).putShort(56, 2)
        fun segment(index: Int, type: Int, offset: Long, address: Long, length: Long) {
            val p = 64 + index * 56
            b.putInt(p, type).putLong(p + 8, offset).putLong(p + 16, address).putLong(p + 32, length)
        }
        segment(0, 1, 0, 0x1000, size.toLong())
        segment(1, 2, dynamicAt.toLong(), 0x1000L + dynamicAt, dynamicSize.toLong())
        val entries = at.map { 1L to it.toLong() } + listOf(5L to 0x1000L + stringsAt, 10L to names.length.toLong(), 0L to 0L)
        entries.forEachIndexed { i, (tag, value) -> b.putLong(dynamicAt + i * 16, tag).putLong(dynamicAt + i * 16 + 8, value) }
        names.forEachIndexed { i, c -> b.put(stringsAt + i, c.code.toByte()) }
        file.writeBytes(b.array())
    }

    private val root by lazy { temp.newFolder("Some Game") }
    private val system by lazy { temp.newFolder("system") }
    private val scout by lazy { temp.newFolder("scout") }

    private fun game(entry: String) = SteamBridgeGames.installed("1", root, File(root, entry), system, scout)

    @Test
    fun theNamesOfTheNeededLibrariesAreRead() {
        elf(File(root, "game"), "libSDL2-2.0.so.0", "libc.so.6")
        assertEquals(listOf("libSDL2-2.0.so.0", "libc.so.6"), ElfLibraries.needed(File(root, "game")))
        File(root, "text").writeText("no program at all, only a text that is longer than the header of one would be, to be sure")
        assertTrue(ElfLibraries.needed(File(root, "text")).isEmpty())
    }

    @Test
    fun aScriptStandsForTheProgramItStarts() {
        File(root, "cstrike.sh").writeText("#!/bin/bash\n./\$NAME\$SUFFIX\n")
        elf(File(root, "cstrike_linux64"))
        elf(File(root, "srcds_linux64"))
        elf(File(root, "bin/vpk"), machine = 3)
        val game = game("cstrike.sh")!!
        assertEquals("cstrike_linux64", game.executable)
        assertEquals("cstrike.sh", game.script)
        assertEquals("", game.workingDir)
    }

    @Test
    fun onlyLibrariesThatNeitherTheGameNorTheSystemHasComeFromTheOldRuntime() {
        elf(File(root, "bin/linux64/game"), "libown.so", "libsystem.so.1", "libold.so.1", "libstdc++.so.6", "libnowhere.so")
        elf(File(root, "bin/linux64/libown.so"), "libold2.so.1")
        elf(File(system, "libsystem.so.1"))
        elf(File(scout, "usr/lib/x86_64-linux-gnu/libold.so.1"), "libdeeper.so.2")
        elf(File(scout, "lib/x86_64-linux-gnu/libold2.so.1"))
        elf(File(scout, "lib/x86_64-linux-gnu/libdeeper.so.2"))
        elf(File(scout, "usr/lib/x86_64-linux-gnu/libsystem.so.1"))
        elf(File(scout, "usr/lib/x86_64-linux-gnu/libstdc++.so.6"))
        val game = game("bin/linux64/game")!!
        assertEquals(
            setOf("usr/lib/x86_64-linux-gnu/libold.so.1", "lib/x86_64-linux-gnu/libold2.so.1", "lib/x86_64-linux-gnu/libdeeper.so.2"), game.legacyLibraries.toSet(),
        )
        assertEquals("bin/linux64", game.libraryDirs.first())
        assertNull(game.script)
    }

    @Test
    fun aGameWithSdlFindsTheControllerItself() {
        elf(File(root, "game"), "libSDL2-2.0.so.0")
        assertFalse(game("game")!!.gamepadInDevInput)
        elf(File(root, "game"), "libX11.so.6")
        assertTrue(game("game")!!.gamepadInDevInput)
    }

    @Test
    fun a32BitGameIsNotForThisRoute() {
        elf(File(root, "game"), machine = 3)
        assertNull(game("game"))
    }
}
