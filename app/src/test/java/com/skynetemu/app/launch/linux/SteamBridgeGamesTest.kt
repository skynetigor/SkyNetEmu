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
        val wide = machine != 3
        val names = StringBuilder("\u0000")
        val at = libraries.map { name -> names.length.also { names.append(name).append('\u0000') } }
        val headerSize = if (wide) 64 else 52
        val rowSize = if (wide) 56 else 32
        val entrySize = if (wide) 16 else 8
        val dynamicAt = headerSize + 2 * rowSize
        val dynamicSize = (libraries.size + 3) * entrySize
        val stringsAt = dynamicAt + dynamicSize
        val size = stringsAt + names.length
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        fun word(place: Int, value: Long) { if (wide) b.putLong(place, value) else b.putInt(place, value.toInt()) }
        b.putInt(0, 0x464c457f).put(4, (if (wide) 2 else 1).toByte()).put(5, 1).putShort(18, machine.toShort())
        word(if (wide) 32 else 28, headerSize.toLong())
        b.putShort(if (wide) 54 else 42, rowSize.toShort()).putShort(if (wide) 56 else 44, 2)
        fun segment(index: Int, type: Int, offset: Long, address: Long, length: Long) {
            val p = headerSize + index * rowSize
            b.putInt(p, type)
            word(p + (if (wide) 8 else 4), offset)
            word(p + (if (wide) 16 else 8), address)
            word(p + (if (wide) 32 else 16), length)
        }
        segment(0, 1, 0, 0x1000, size.toLong())
        segment(1, 2, dynamicAt.toLong(), 0x1000L + dynamicAt, dynamicSize.toLong())
        val entries = at.map { 1L to it.toLong() } + listOf(5L to 0x1000L + stringsAt, 10L to names.length.toLong(), 0L to 0L)
        entries.forEachIndexed { i, (tag, value) -> word(dynamicAt + i * entrySize, tag); word(dynamicAt + i * entrySize + entrySize / 2, value) }
        names.forEachIndexed { i, c -> b.put(stringsAt + i, c.code.toByte()) }
        file.writeBytes(b.array())
    }

    private val root by lazy { temp.newFolder("Some Game") }
    private val rootfs by lazy { temp.newFolder("rootfs") }
    private val system get() = File(rootfs, "usr/lib/x86_64-linux-gnu")
    private val scout by lazy { temp.newFolder("scout") }

    private fun game(entry: String) = SteamBridgeGames.installed("1", root, File(root, entry), rootfs, scout)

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
    fun a32BitGameTakesThe32BitLibraries() {
        elf(File(root, "bin/game"), "libold.so.1", "libsystem.so.1", "libown.so", machine = 3)
        elf(File(root, "lib/i686/libown.so"), "libold2.so.1", machine = 3)
        elf(File(rootfs, "usr/lib/i386-linux-gnu/libsystem.so.1"), machine = 3)
        elf(File(scout, "usr/lib/i386-linux-gnu/libold.so.1"), machine = 3)
        elf(File(scout, "lib/i386-linux-gnu/libold2.so.1"), machine = 3)
        elf(File(scout, "usr/lib/x86_64-linux-gnu/libold.so.1"))
        val game = game("bin/game")!!
        assertTrue(game.is32)
        assertEquals(setOf("usr/lib/i386-linux-gnu/libold.so.1", "lib/i386-linux-gnu/libold2.so.1"), game.legacyLibraries.toSet())
        assertTrue("lib/i686" in game.libraryDirs)
    }

    @Test
    fun anAdaptersGameGetsItsOldLibrariesOnlyWhenItIs32BitAndNamesNone() {
        elf(File(root, "bin/game"), "libold.so.1", machine = 3)
        elf(File(scout, "usr/lib/i386-linux-gnu/libold.so.1"), machine = 3)
        val known = SteamBridgeGame("1", root.name, "bin/game", null, steamIpc = true, libraryDirs = listOf("bin"), is32 = true)
        assertEquals(listOf("usr/lib/i386-linux-gnu/libold.so.1"), SteamBridgeGames.complete(known, root, rootfs, scout).legacyLibraries)
        assertEquals(listOf("mine"), SteamBridgeGames.complete(known.copy(legacyLibraries = listOf("mine")), root, rootfs, scout).legacyLibraries)
        assertTrue(SteamBridgeGames.complete(known.copy(is32 = false), root, rootfs, scout).legacyLibraries.isEmpty())
    }

    @Test
    fun aLibraryThatAnOldOneLoadsWhileItRunsComesWithIt() {
        elf(File(root, "game"), "libimage.so.0")
        val image = File(scout, "usr/lib/x86_64-linux-gnu/libimage.so.0")
        elf(image)
        image.appendText("\u0000libpng12.so.0\u0000libsystem.so.1\u0000libnowhere.so.3\u0000")
        elf(File(scout, "lib/x86_64-linux-gnu/libpng12.so.0"))
        elf(File(scout, "lib/x86_64-linux-gnu/libsystem.so.1"))
        elf(File(system, "libsystem.so.1"))
        assertEquals(
            setOf("usr/lib/x86_64-linux-gnu/libimage.so.0", "lib/x86_64-linux-gnu/libpng12.so.0"), game("game")!!.legacyLibraries.toSet(),
        )
    }

    private fun own(entry: String) = SteamBridgeGames.own(File(root, entry), rootfs, scout)

    @Test
    fun aKnownGameIsFoundInAnyFolderByItsProgramOrItsScript() {
        elf(File(root, "bin/AlienIsolation"))
        File(root, "AlienIsolation.sh").writeText("#!/bin/bash\n")
        for (entry in listOf("bin/AlienIsolation", "AlienIsolation.sh")) {
            val own = own(entry)!!
            assertEquals(root, own.root)
            assertEquals("bin/AlienIsolation", own.game.executable)
            assertTrue("usr/lib/x86_64-linux-gnu/libSDL2_image-2.0.so.0" in own.game.legacyLibraries)
            assertFalse(own.game.steamIpc)
        }
        // Another game's program of a longer name is not it.
        elf(File(root, "other/notbin/AlienIsolation2"))
        assertEquals("other/notbin/AlienIsolation2", "other/notbin/" + own("other/notbin/AlienIsolation2")!!.game.executable)
    }

    @Test
    fun anUnknownGameIsTheFolderAboveItsProgramsAndStartsWhereItDidBefore() {
        elf(File(root, "bin/linux_x64/game"), "libold.so.1")
        elf(File(root, "lib64/libown.so"))
        elf(File(scout, "usr/lib/x86_64-linux-gnu/libold.so.1"))
        val own = own("bin/linux_x64/game")!!
        assertEquals(root, own.root)
        assertEquals("bin/linux_x64", own.game.workingDir)
        assertTrue("lib64" in own.game.libraryDirs)
        assertEquals(listOf("usr/lib/x86_64-linux-gnu/libold.so.1"), own.game.legacyLibraries)
        File(root, "start.sh").writeText("#!/bin/bash\nbin/other\n")
        elf(File(root, "bin/other"))
        assertEquals("", own("start.sh")!!.game.workingDir)
        assertEquals("bin/other", own("start.sh")!!.game.executable)
    }

    @Test
    fun theOldRuntimeIsNeededOnlyForLibrariesNobodyHas() {
        elf(File(root, "game"), "libsystem.so.1", "libown.so", "libc.so.6")
        elf(File(root, "libown.so"))
        elf(File(system, "libsystem.so.1"))
        assertFalse(SteamBridgeGames.needsScout(File(root, "game"), rootfs))
        elf(File(root, "libown.so"), "libold.so.1")
        assertTrue(SteamBridgeGames.needsScout(File(root, "game"), rootfs))
    }
}
