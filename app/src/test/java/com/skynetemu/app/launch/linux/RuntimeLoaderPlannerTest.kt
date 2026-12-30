package com.skynetemu.app.launch.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The start through the runtime's loader: the order of LD_PRELOAD (libskypath first, except for the Steam host) and the path table. */
class RuntimeLoaderPlannerTest {
    private fun arguments(first: Boolean = false, sessionExists: Boolean = true, venus: String? = null, command: String = "/usr/bin/env") = RuntimeLoaderPlanner.plan(
        RuntimeLoaderInputs(
            rt = "/rt", home = "/home", paths = listOf("/root" to "/home", "/dev" to "/dev"), guestEnv = listOf("HOME=/root"), guestCommand = listOf(command, "/bin/true"),
            skypath = "/app/skypath.so", patchedLibcFolder = "/libc", sessionLibraryExists = sessionExists, shim = "/app/shim.so", sessionLibraryFirst = first, venusLibrary = venus,
        ),
    ).arguments

    private fun preload(first: Boolean, sessionExists: Boolean = true, venus: String? = null) =
        arguments(first, sessionExists, venus).first { it.startsWith("LD_PRELOAD=") }.removePrefix("LD_PRELOAD=")

    @Test fun defaultOrderIsSkypathThenSessionThenShim() = assertEquals("/app/skypath.so:/rt/usr/local/lib/libblsession.so:/app/shim.so", preload(false))

    @Test fun steamPutsTheSessionLibraryFirst() = assertEquals("/rt/usr/local/lib/libblsession.so:/app/skypath.so:/app/shim.so", preload(true))

    @Test fun withoutASessionLibraryNothingChanges() {
        assertEquals("/app/skypath.so:/app/shim.so", preload(false, sessionExists = false))
        assertEquals("/app/skypath.so:/app/shim.so", preload(true, sessionExists = false))
    }

    @Test fun venusComesLast() = assertEquals("/app/skypath.so:/rt/usr/local/lib/libblsession.so:/app/shim.so:/app/venus.so", preload(false, venus = "/app/venus.so"))

    @Test fun aProgramIsStartedAtItsPlaceOnThePhone() {
        assertTrue("/rt/usr/bin/env" in arguments())
        assertTrue("/home/game" in arguments(command = "/root/game"))
        assertTrue("/root=/home" in arguments().first { it.startsWith("SKY_PATHMAP=") }.removePrefix("SKY_PATHMAP=").split("|"))
    }
}
