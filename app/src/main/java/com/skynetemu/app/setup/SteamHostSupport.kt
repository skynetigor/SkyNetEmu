package com.skynetemu.app.setup

/**
 * Whether the Steam part of a Windows game the app installed from Steam (the host `steamhost.exe` that logs on for the game) works with a Wine/Proton build, from what was
 * seen on the device (2026-12-28, one game, PICO PARK): Proton 9 ARM64EC works; Proton 10.0-5 ARM64EC cannot load `steamclient64.dll` (LoadLibrary error 998, so the game says
 * Steam must be running); in an x86_64 (Box64) environment the host never gets past "starting". Everything else is not known.
 */
object SteamHostSupport {
    enum class Status { WORKS, FAILS, UNTESTED }

    private val WORKS = setOf("proton-9.0-arm64ec")
    private val FAILS = setOf("proton-10.0-5-arm64ec")

    @JvmStatic
    fun status(buildId: String, kind: EnvironmentKind): Status = when {
        buildId in WORKS -> Status.WORKS
        buildId in FAILS -> Status.FAILS
        kind == EnvironmentKind.WINDOWS_X86_64 -> Status.FAILS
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
