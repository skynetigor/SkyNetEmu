package com.skynetemu.app.setup

/**
 * Whether the Steam part of a Windows game the app installed from Steam (the host `steamhost.exe` that logs on for the game) works with a Wine/Proton build, from what was
 * seen on the device: Proton 9 ARM64EC works (PICO PARK, 2026-12-28); Proton 9 x86_64 with Box64 works (Spacewar, which does not start without Steam, and Among Us,
 * 2026-12-29); Proton 10.0-5 ARM64EC cannot load `steamclient64.dll` (LoadLibrary error 998, so the game says Steam must be running). Everything else is not known.
 */
object SteamHostSupport {
    enum class Status { WORKS, FAILS, UNTESTED }

    private val WORKS = setOf("proton-9.0-arm64ec", "proton-9.0-x86_64")
    private val FAILS = setOf("proton-10.0-5-arm64ec")

    @JvmStatic
    fun status(buildId: String, kind: EnvironmentKind): Status = when {
        buildId in WORKS -> Status.WORKS
        buildId in FAILS -> Status.FAILS
        else -> Status.UNTESTED
    }

    /** The words after a build's name in the picker, for a game that needs Steam; empty when the build is known to work. */
    @JvmStatic
    fun note(status: Status): String = when (status) {
        Status.WORKS -> ""
        Status.FAILS -> " · Steam does not work"
        Status.UNTESTED -> " · Steam untested"
    }
}
