package com.skynetemu.app.launch.linux

import java.io.File

/** What the GPU memory budget layer needs, read once at the edge (the layer's own files are staged there too). */
data class GpuMemoryFacts(
    /** The normalised budget in MiB, "0" for none. */
    val megabytes: String,
    val layerRoot: String,
)

/**
 * Everything the plan of a direct FEX-on-Android-libc launch reads, as plain data, built once at the edge (the reader in
 * `com.winlator.cmod.linux.LinuxFexBionicDirect`). Planning never looks at a device, a Context or a file: whatever it needs to
 * know about one is a field here, and every path is the text the old builder would have computed from the same facts.
 */
data class FexBionicInputs(
    /** The x86-64 program on the host. */
    val executable: String,
    val arguments: List<String>,
    /** The program's own environment: the session's entries, then the shortcut command's, in order. */
    val guestEnv: Map<String, String>,
    /** The container's home folder; [directHome] is what the program sees as HOME (the same folder for a direct launch). */
    val home: String,
    val directHome: String,
    /** A Steam application id when the program is started on behalf of Steam; null for a direct launch. */
    val appId: String?,
    val filesDir: String,
    val imageFsRoot: String,
    val rootfsDir: String,
    /** The staged FEX binary; its folder is where FEX keeps its server socket, its data and its configuration. */
    val fexBinary: String,
    val launchParent: String,
    val guestThunksDir: String,
    val thunksDb: String,
    /** The text of the FEX configuration the session starts from. */
    val configJson: String,
    /** The host process's base environment (what the Android-libc sessions start from). */
    val hostBaseEnv: Map<String, String>,
    /** The LD_LIBRARY_PATH of the program (the program's folder, then its own list). */
    val libraries: String,
    val guestShims: List<String>,
    val sigsysLibrary: String?,
    val externalStorage: String,
    /** A Steam game's own thunk selection (its launch files), when it has one. */
    val steamThunksJson: String?,
    /** KEY=value lines for the host process (development builds only), or null. */
    val devHostEnv: String?,
    val gpuMemory: GpuMemoryFacts,
    val cpuList: String?,
    /** The container's game data root extra, and what it resolves to on the host (null when unresolvable). */
    val gameRoot: String,
    val resolvedGameRoot: String?,
    /** Which of the candidate working directories exist as folders. */
    val existingDirectories: Set<String>,
    /**
     * A second program started in the same session (a sidecar) gives its FEX configuration and thunk selection files a name of its own
     * (`<name>.json`, `ThunkConfig64-<name>.json`), so that planning it does not rewrite the files the game's FEX processes read. Null for
     * the game itself (`Direct.json`) and for a Steam game (its application id).
     */
    val configName: String? = null,
    /** The program is a 32-bit x86 one: its audio plugins are the root filesystem's i386 ones, and it draws through the 32-bit Vulkan thunk only. */
    val is32: Boolean = false,
    /** The scratch folder (/tmp) of a game from a folder of the person's own, or null for FEX's. */
    val ownTmp: String? = null,
) {
    /** The folder of the staged FEX: its server socket, shared memory, data, config and cache live below it. */
    val directory: String get() = File(fexBinary).parent

    companion object {
        /**
         * Guest variables a launch may set to steer its own plan; the edge takes them out of the program's environment ([configName], and extra
         * x86-64 libraries the program preloads, `:` separated). Neither is set for a game.
         */
        const val CONFIG_NAME_ENV = "SKY_FEX_CONFIG_NAME"
        const val EXTRA_SHIMS_ENV = "SKY_FEX_EXTRA_SHIMS"

        /** The program's folder, then its own LD_LIBRARY_PATH with the guest's /root pointing at [home]. */
        fun librariesFor(executable: String, guestEnv: Map<String, String>, home: String): String =
            File(executable).parent + ":" + (guestEnv["LD_LIBRARY_PATH"] ?: "").replace("/root", home)
    }
}
