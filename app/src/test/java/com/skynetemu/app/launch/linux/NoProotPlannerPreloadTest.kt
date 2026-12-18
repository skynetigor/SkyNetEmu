package com.skynetemu.app.launch.linux

import org.junit.Assert.assertEquals
import org.junit.Test

/** The LD_PRELOAD of a session without proot: libskypath first, the session library after it, except for the Steam client (session library first). */
class NoProotPlannerPreloadTest {
    private fun preload(first: Boolean, sessionExists: Boolean = true, shim: String? = "/app/shim.so"): String {
        val plan = NoProotPlanner.plan(
            NoProotInputs(
                rt = "/rt", home = "/home", prootArguments = emptyList(), guestEnv = listOf("HOME=/root"), guestCommand = listOf("/usr/bin/env", "/bin/true"),
                skypath = "/app/skypath.so", patchedLibcFolder = "/libc", sessionLibraryExists = sessionExists, shim = shim, sessionLibraryFirst = first,
            ),
        )
        return plan.arguments.first { it.startsWith("LD_PRELOAD=") }.removePrefix("LD_PRELOAD=")
    }

    @Test fun defaultOrderIsSkypathThenSessionThenShim() = assertEquals("/app/skypath.so:/rt/usr/local/lib/libblsession.so:/app/shim.so", preload(false))

    @Test fun steamPutsTheSessionLibraryFirst() = assertEquals("/rt/usr/local/lib/libblsession.so:/app/skypath.so:/app/shim.so", preload(true))

    @Test fun withoutASessionLibraryNothingChanges() {
        assertEquals("/app/skypath.so:/app/shim.so", preload(false, sessionExists = false))
        assertEquals("/app/skypath.so:/app/shim.so", preload(true, sessionExists = false))
    }
}
