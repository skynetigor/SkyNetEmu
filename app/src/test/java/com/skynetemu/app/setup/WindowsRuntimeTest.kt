package com.skynetemu.app.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsRuntimeTest {
    private val x86 = EnvironmentKind.WINDOWS_X86_64
    private val ec = EnvironmentKind.WINDOWS_ARM64EC
    private val native = EnvironmentKind.WINDOWS_NATIVE_ARM64
    private val kinds = mapOf(
        "proton-9-x64" to setOf(x86), "proton-10-x64" to setOf(x86), "proton-10-ec" to setOf(ec), "proton-9-arm64" to setOf(native), "gamenative" to setOf(native, ec),
    )
    private val present = setOf("proton-9-x64", "proton-10-x64", "proton-10-ec", "proton-9-arm64", "gamenative")
    private fun choose(container: String, kind: EnvironmentKind, asked: String?, installed: Set<String> = present) =
        WindowsRuntime.effectiveVersion(container, kind, asked, { kinds[it].orEmpty() }, { it in installed })

    @Test fun noChoiceMeansTheContainersWine() {
        for (asked in listOf(null, "", "  ")) {
            val c = choose("proton-9-x64", x86, asked)
            assertEquals("proton-9-x64", c.version); assertFalse(c.fromShortcut); assertEquals(RuntimeFallback.NONE, c.fallback)
        }
    }

    @Test fun theContainersOwnVersionIsNotAnOverride() {
        val c = choose("proton-9-x64", x86, "proton-9-x64")
        assertFalse(c.fromShortcut); assertEquals(RuntimeFallback.NONE, c.fallback)
    }

    @Test fun anInstalledBuildOfTheSameKindIsUsed() {
        val c = choose("proton-9-x64", x86, "proton-10-x64")
        assertEquals("proton-10-x64", c.version); assertTrue(c.fromShortcut); assertEquals(RuntimeFallback.NONE, c.fallback)
        val e = choose("proton-10-ec", ec, "gamenative")
        assertEquals("gamenative", e.version); assertTrue(e.fromShortcut)
    }

    @Test fun aBuildThatIsNotInstalledFallsBackWithAReason() {
        val c = choose("proton-9-x64", x86, "proton-10-x64", installed = setOf("proton-9-x64"))
        assertEquals("proton-9-x64", c.version); assertFalse(c.fromShortcut)
        assertEquals(RuntimeFallback.NOT_INSTALLED, c.fallback); assertEquals("proton-10-x64", c.requested)
    }

    @Test fun aBuildOfAnotherKindFallsBackWithAReason() {
        val c = choose("proton-9-x64", x86, "proton-10-ec")
        assertEquals("proton-9-x64", c.version); assertEquals(RuntimeFallback.WRONG_KIND, c.fallback)
        val n = choose("proton-9-arm64", native, "proton-10-x64")
        assertEquals(RuntimeFallback.WRONG_KIND, n.fallback)
    }

    @Test fun anUnknownBuildIsNeverUsed() {
        val c = choose("proton-9-x64", x86, "mystery", installed = present + "mystery")
        assertEquals("proton-9-x64", c.version); assertEquals(RuntimeFallback.WRONG_KIND, c.fallback)
    }

    @Test fun theToastNamesTheBuildOnlyWhenSomethingWasNotUsed() {
        assertNull(WindowsRuntime.fallbackMessage(choose("proton-9-x64", x86, "proton-10-x64")))
        assertTrue(WindowsRuntime.fallbackMessage(choose("proton-9-x64", x86, "proton-10-ec"))!!.contains("proton-10-ec"))
        assertTrue(WindowsRuntime.fallbackMessage(choose("proton-9-x64", x86, "proton-10-x64", installed = emptySet()))!!.contains("not installed"))
    }

    @Test fun aWineNamedByAShortcutIsInUseByThatGame() {
        val users = listOf("Alpha" to null, "Beta" to "", "Gamma" to "proton-10-x64", "Delta" to "proton-9-x64")
        assertEquals("Gamma", WindowsRuntime.firstUser("proton-10-x64", users))
        assertEquals("Delta", WindowsRuntime.firstUser("proton-9-x64", users))
        assertNull(WindowsRuntime.firstUser("proton-10-ec", users))
    }

    @Test fun aDesktopOnABuildThatServesSeveralKindsGetsFexFirst() {
        assertEquals(ec, WindowsRuntime.desktopKind(setOf(native, ec)))
        assertEquals(ec, WindowsRuntime.desktopKind(setOf(ec, x86)))
        assertEquals(x86, WindowsRuntime.desktopKind(setOf(x86)))
        assertEquals(native, WindowsRuntime.desktopKind(setOf(native)))
        assertNull(WindowsRuntime.desktopKind(emptySet()))
    }
}
