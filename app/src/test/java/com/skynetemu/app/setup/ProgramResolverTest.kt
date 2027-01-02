package com.skynetemu.app.setup

import com.winlator.cmod.core.ExecutableKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProgramResolverTest {
    @get:Rule val temp = TemporaryFolder()

    private fun elf(file: File, machine: Int) {
        file.parentFile.mkdirs()
        val h = ByteArray(64); h[0] = 0x7f; h[1] = 'E'.code.toByte(); h[2] = 'L'.code.toByte(); h[3] = 'F'.code.toByte(); h[4] = 2; h[5] = 1
        h[18] = (machine and 0xff).toByte(); h[19] = (machine shr 8).toByte()
        file.writeBytes(h)
    }

    private fun script(file: File, body: String) { file.parentFile.mkdirs(); file.writeText("#!/bin/bash\n$body\n") }

    @Test fun aFeralScriptResolvesToTheProgramInBin() {
        val root = temp.newFolder()
        script(File(root, "TombRaider.sh"), "cd \"\$GAMEROOT/bin\"\nexec ./TombRaider \"\$@\"")
        elf(File(root, "bin/TombRaider"), 3)
        elf(File(root, "bin/feral_linux_crash_reporter"), 3)
        val r = ProgramResolver.resolveScript(File(root, "TombRaider.sh"))!!
        assertEquals("TombRaider", r.file.name)
        assertEquals(ExecutableKind.LINUX_X86, r.kind)
    }

    @Test fun a64BitProgramIsFoundTheSameWay() {
        val root = temp.newFolder()
        script(File(root, "AlienIsolation.sh"), "cd \"\$GAMEROOT/bin\"\n./AlienIsolation")
        elf(File(root, "bin/AlienIsolation"), 62)
        assertEquals(ExecutableKind.LINUX_X64, ProgramResolver.resolveScript(File(root, "AlienIsolation.sh"))!!.kind)
    }

    @Test fun theProgramNamedLikeTheScriptWinsWhenTheScriptNamesNone() {
        val root = temp.newFolder()
        script(File(root, "game.sh"), "echo start")
        elf(File(root, "bin/game"), 183); elf(File(root, "bin/helper"), 62)
        assertEquals(ExecutableKind.LINUX_ARM64, ProgramResolver.resolveScript(File(root, "game.sh"))!!.kind)
    }

    @Test fun aLoneProgramIsTheAnswerAndLibrariesAreNeverPrograms() {
        val root = temp.newFolder()
        script(File(root, "run.sh"), "echo")
        elf(File(root, "libfoo.so.1"), 62); elf(File(root, "bin/only"), 3)
        assertEquals(ExecutableKind.LINUX_X86, ProgramResolver.resolveScript(File(root, "run.sh"))!!.kind)
    }

    @Test fun anOpenChoiceIsNotGuessed() {
        val root = temp.newFolder()
        script(File(root, "run.sh"), "echo")
        elf(File(root, "bin/a"), 3); elf(File(root, "bin/b"), 3)
        assertNull(ProgramResolver.resolveScript(File(root, "run.sh")))
        // Two programs of different architectures with nothing naming either: the single 64-bit one is preferred.
        val mixed = temp.newFolder()
        script(File(mixed, "run.sh"), "echo"); elf(File(mixed, "bin/a"), 3); elf(File(mixed, "bin/b"), 62)
        assertEquals(ExecutableKind.LINUX_X64, ProgramResolver.resolveScript(File(mixed, "run.sh"))!!.kind)
    }

    @Test fun refineOnlyTouchesScripts() {
        val root = temp.newFolder()
        script(File(root, "run.sh"), "./p"); elf(File(root, "p"), 3)
        assertEquals(ExecutableKind.LINUX_X86, ProgramResolver.refine(File(root, "run.sh"), ExecutableKind.LINUX_SCRIPT))
        assertEquals(ExecutableKind.LINUX_X64, ProgramResolver.refine(File(root, "p"), ExecutableKind.LINUX_X64))
        assertEquals(ExecutableKind.LINUX_SCRIPT, ProgramResolver.refine(File(temp.newFolder(), "x.sh"), ExecutableKind.LINUX_SCRIPT))
    }

    @Test fun aProgramInAFolderTheScriptNamesIsFoundByTheRestOfItsName() {
        val root = temp.newFolder()
        script(File(root, "assaultcube.sh"), "SYSTEM_NAME=linux_\nMACHINE_NAME=64_\nexec \"${'$'}{CUBE_DIR}/bin_unix/${'$'}{SYSTEM_NAME}${'$'}{MACHINE_NAME}client\"")
        elf(File(root, "bin_unix/linux_64_client"), 62); elf(File(root, "bin_unix/linux_64_server"), 62)
        elf(File(root, "elsewhere/linux_64_client"), 3)
        assertEquals("bin_unix/linux_64_client", ProgramResolver.resolveScript(File(root, "assaultcube.sh"))!!.file.relativeTo(root).path)
    }
}
