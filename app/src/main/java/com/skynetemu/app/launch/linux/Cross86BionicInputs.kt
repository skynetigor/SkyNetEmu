package com.skynetemu.app.launch.linux

import java.io.File

/**
 * Everything the plan of a direct Cross86 launch reads, as plain data built once at the edge (`LinuxCross86BionicDirect`). Planning never
 * looks at a device, a Context or a file.
 *
 * Cross86 is one process: the loader maps the x86-64 program into its own address space and translates it, so the program's environment
 * is the process environment. Vulkan goes to a Venus server in the app's own process tree (see [Cross86Venus]); [hostBaseEnv] is the
 * environment that server starts from.
 */
data class Cross86BionicInputs(
    /** The x86-64 program on the host. */
    val executable: String,
    val arguments: List<String>,
    /** The program's own environment: the session's entries, then the shortcut command's, in order. */
    val guestEnv: Map<String, String>,
    val home: String,
    val filesDir: String,
    val imageFsRoot: String,
    val rootfsDir: String,
    /** The installed loader (`bin/loader-linux` of the Cross86 build). */
    val loader: String,
    val launchParent: String,
    /** The x86-64 shims the program preloads, in order. */
    val guestShims: List<String>,
    /** The program's folder, then its own library path. */
    val libraries: String,
    /** The environment the host Vulkan driver runs in (the Android-libc base environment). */
    val hostBaseEnv: Map<String, String>,
    /** The app's native library folder (holds the Venus server). */
    val nativeLibDir: String,
    val cacheDir: String,
    val externalStorage: String,
    val cpuList: String?,
    val gameRoot: String,
    val resolvedGameRoot: String?,
    val existingDirectories: Set<String>,
    /** The loader's preset (`CROSS86_PRESET`: performance, compat or strict); empty leaves the loader's default. */
    val preset: String = "",
    /**
     * Present through DRI3 pixmaps (the Venus server's linear dma-bufs, the app's Vulkan view imports them) instead of copying every frame
     * through the X socket (`MESA_VK_WSI_DEBUG=sw`). On when the shortcut's Vulkan present is native and the phone has Turnip (Adreno).
     */
    val nativePresent: Boolean = false,
) {
    /** The folder of this emulator's session files (ALSA configuration, platform TLS links). */
    val directory: String get() = File(File(filesDir, "linux-cross86").path).path

    /** The Venus socket the program and the server meet on. */
    val venusSocket: String get() = File(File(filesDir, "venus"), "vtest.sock").path

    /** Mesa's Venus ICD manifest in the root filesystem. */
    val venusIcd: String get() = File(rootfsDir, "usr/share/vulkan/icd.d/virtio_icd.json").path
}
