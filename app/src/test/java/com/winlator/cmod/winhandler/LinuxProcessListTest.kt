package com.winlator.cmod.winhandler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The Linux Task Manager's process names, and which processes of a /proc tree belong to the launch. */
class LinuxProcessListTest {
    private fun cmd(vararg words: String) = words.joinToString("\u0000") + "\u0000"

    @Test
    fun emulatorWrappersAreSkippedToTheProgram() {
        assertEquals("BeamNG.drive.x64", LinuxProcessList.nameOf(cmd("/data/x/fex-2611/FEX", "/games/BinLinux/BeamNG.drive.x64", "-nosteam")))
        assertEquals("BeamNG.Earth", LinuxProcessList.nameOf(cmd("FEX", "/x/BeamNG.Earth/BeamNG.Earth", "--server")))
        assertEquals("game", LinuxProcessList.nameOf(cmd("/system/bin/taskset", "ff", "/bin/bionic-launch-parent", "/x/FEX", "/g/game")))
        assertEquals("game", LinuxProcessList.nameOf(cmd("env", "A=1", "FEX", "-x", "/g/game")))
    }

    @Test
    fun theContainerSupervisorAndTheProgramLoaderAreSkipped() {
        assertEquals("libpulseaudio.so", LinuxProcessList.nameOf(cmd("/data/app/x/lib/arm64/libcontainer_supervisor.so", "SKYNET_ROOT_EXIT_a1b", "/data/x/pulseaudio/libpulseaudio.so", "--system=false")))
        assertEquals("gamepad-test", LinuxProcessList.nameOf(cmd("/d/ld-linux-aarch64.so.1", "--library-path", "/d/a:/d/b", "/usr/bin/gamepad-test")))
        assertEquals("bash", LinuxProcessList.nameOf(cmd("/data/app/x/lib/arm64/libcontainer_supervisor.so", "SKYNET_ROOT_EXIT_cf6", "/system/bin/env", "-i", "HOME=/root", "PATH=/usr/bin", "/d/ld-linux-aarch64.so.1", "--library-path", "/d", "/bin/bash", "-c", "x")))
    }

    @Test
    fun aProgramKeepsItsOwnName() {
        assertEquals("Launcher", LinuxProcessList.nameOf(cmd("/data/user/0/app/files/linux-beammp/Launcher", "--port", "4444")))
        assertEquals("FEXServer", LinuxProcessList.nameOf(cmd("/x/FEXServer", "-f")))
        assertEquals("", LinuxProcessList.nameOf(""))
    }

    @Test
    fun aWrapperWithNoProgramShowsItself() {
        assertEquals("FEX", LinuxProcessList.nameOf(cmd("/x/FEX", "-v")))
    }

    @Test
    fun onlyDescendantsOfTheRootOfTheSameUserAreListed() {
        val proc = Files.createTempDirectory("proc").toFile()
        fun process(pid: Int, parent: Int, uid: Int, name: String, args: String, rssKb: Int) {
            val dir = File(proc, pid.toString()).also { it.mkdirs() }
            File(dir, "stat").writeText("$pid ($name) S $parent 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0")
            File(dir, "status").writeText("Name:\t$name\nUid:\t$uid\t$uid\t$uid\t$uid\nVmRSS:\t$rssKb kB\n")
            File(dir, "cmdline").writeText(args)
        }
        process(100, 1, 10515, "app", cmd("app"), 1)                                       // the root: not listed itself
        process(101, 100, 10515, "FEX", cmd("/x/FEX", "/g/game"), 2048)                    // a child
        process(102, 101, 10515, "FEX", cmd("/x/FEX", "/g/helper"), 1024)                  // a grandchild
        process(103, 1, 10515, "other", cmd("other"), 5)                                   // not a descendant
        process(104, 100, 9999, "foreign", cmd("foreign"), 5)                              // another user's
        val list = LinuxProcessList.list(proc, 100, 10515)
        assertEquals(listOf(101, 102), list.map { it.pid })
        assertEquals(listOf("game", "helper"), list.map { it.name })
        assertEquals(2048L * 1024, list[0].memoryUsage)
        assertTrue(proc.deleteRecursively())
    }
}
