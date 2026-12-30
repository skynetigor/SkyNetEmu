package com.skynetemu.app.launch.linux

/**
 * A Steam game the direct FEX bridge may start (inventory variant L7): its install folder, its x86-64 executable and what it needs
 * around it. Plain data; nothing here is read from a device.
 */
data class SteamBridgeGame(
    val appId: String,
    val folder: String,
    /** The executable, relative to the install folder. */
    val executable: String,
    /** The start script that stands for the executable in Steam's request (Feral's), or null. */
    val script: String?,
    /**
     * Whether the game sees the Steam client's shared memory (/dev/shm); without it the game's Steam API fails to start and the game
     * runs without Steam.
     */
    val steamIpc: Boolean,
    /** The folders of the install that carry the game's own libraries, relative to it ("" is the install folder itself). */
    val libraryDirs: List<String>,
    /** Old libraries it needs from the Steam Linux Runtime (scout), as paths in that runtime. */
    val legacyLibraries: List<String> = emptyList(),
    /** The working directory relative to the install folder, or null for the executable's own folder. */
    val workingDir: String? = null,
    /** Variables the game's own start script sets, as KEY=VALUE. */
    val environment: List<String> = emptyList(),
    /** Libraries taken from Valve's sniper runtime (names without the minor version) for a game built against its older userland. */
    val sniperLibraries: List<String> = emptyList(),
    /** Extra guest libraries (from assets/linux-shim) to preload for this game only. */
    val preloads: List<String> = emptyList(),
    /** Libraries (built for Android) preloaded into the FEX host process itself, bionic FEX only. */
    val hostPreloads: List<String> = emptyList(),
    /** Whether the guest's /root is the Linux home (the paths the Steam client hands out, such as the game's user data folder). */
    val mapRoot: Boolean = false,
    /** Variables only the FEX variants get (as KEY=VALUE), after [environment]. */
    val fexEnvironment: List<String> = emptyList(),
    /**
     * The Box64 variant (Android Box64) only: this game's guest libraries (from assets/linux), preloaded in this order before the shared
     * memory shim. [preloads] are the FEX variants' and are not used here.
     */
    val box64Preloads: List<String> = emptyList(),
    /**
     * The Box64 variant only: whether the session's own guest preloads (the gamepad and CEF shims) are left out, so that only [box64Preloads] and the
     * shared memory shim are preloaded. The gamepad shim cannot be relocated by Box64 on bionic (it imports the robust mutex functions).
     */
    val box64OwnPreloadsOnly: Boolean = false,
    /** The Box64 variant only: libraries built for Android (from assets/linux) preloaded into the Box64 process itself. */
    val box64HostPreloads: List<String> = emptyList(),
    /** The Box64 variant only: variables of the Box64 process itself (as KEY=VALUE), whatever their name. */
    val box64HostEnvironment: List<String> = emptyList(),
    /** The Box64 variant only: the Box64 build (an asset of assets/linux) this game needs instead of the shipped one, or null. */
    val box64Binary: String? = null,
    /**
     * Bionic FEX only: the game lists `/dev/input` itself (its own evdev code, not SDL with SDL_JOYSTICK_DEVICE), so the folder where the app
     * writes the controllers' events stands in for it (libskypathmap) and the gamepad shim finds its files (SKY_INPUT_DIR).
     */
    val gamepadInDevInput: Boolean = false,
    /** The program is a 32-bit x86 one: it runs on bionic FEX whatever the container's emulator, with the 32-bit shims, Steam library and Vulkan thunk. */
    val is32: Boolean = false,
    /** Libraries of the game's own library folders to preload, by name (what its start script puts in LD_PRELOAD; a path could hold a space). FEX variants only. */
    val ownPreloads: List<String> = emptyList(),
) {
    /** The game's own library folders under [gameRoot], joined as a library path. */
    fun libraryPath(gameRoot: String): String {
        val path = StringBuilder()
        for (dir in libraryDirs) path.append(if (path.isEmpty()) "" else ":").append(if (dir.isEmpty()) gameRoot else "$gameRoot/$dir")
        return path.toString()
    }
}
