package com.skynetemu.app.launch.linux

/** The program's x86-64 libraries of the root filesystem, listed once at the edge: what `filteredLibs` needs to decide and to link. */
data class X86LibsFacts(
    /** The root filesystem's `usr/lib/x86_64-linux-gnu`. */
    val libDir: String,
    /** The names in [libDir] in listing order; null when the folder cannot be listed (the folder itself is then used as it is). */
    val names: List<String>?,
    val lastModified: Long,
    /** The names inside the folder of links, to find the marker of an earlier, complete run. */
    val existingLinkFolderEntries: Set<String>,
)

/** The ALSA Pulse configuration the session points the program at; present only when both plugins exist and the file was written. */
data class AlsaPulseFacts(val configPath: String, val pluginDir: String)

/**
 * Everything the plan of a direct Box64-on-Android-libc launch (L4) reads, as plain data, built once at the edge
 * (`com.winlator.cmod.linux.LinuxBox64BionicDirect`). Entries of the guest environment and of the command are kept as the text the
 * old builder got, the `/root` rewriting and the filters are the planner's.
 */
data class Box64BionicInputs(
    /** The x86-64 program on the host. */
    val hostProgram: String,
    /** The command's words after the program's wrappers, as given (`/root` is rewritten by the plan). */
    val arguments: List<String>,
    /** The session's program environment (KEY=value text, as the glibc session would have given it). */
    val guestEnv: List<String>,
    /** The shortcut command's own variables (KEY=value text). */
    val commandEnv: List<String>,
    val home: String,
    val filesDir: String,
    /** The staged Android Box64 (the shipped one, or the debug override's copy), and the launch parent. */
    val box64: String,
    val launchParent: String,
    val native: NativeEnvironmentFacts,
    val lsfg: LsfgHostFacts,
    /** `files/linux-bionic/platform-tls`, or null when its links could not be made (the old builder then goes without). */
    val platformTls: String?,
    val gpuMemory: GpuMemoryLayerFacts,
    val alsa: AlsaPulseFacts?,
    /** The x86-64 libraries; null when no root filesystem is installed. */
    val x86Libs: X86LibsFacts?,
    /** The staged library that says "no OpenGL" (the folder of links to it is made when it is there). */
    val noGlLibrary: String?,
    /** Which of the OpenGL library names already exist in the folder of links. */
    val noGlExisting: Set<String>,
    val sessionShmDir: String,
    /** Names among the Chromium resources that exist as files in the program's folder / that exist (any kind) in the game folder above. */
    val cefProgramFiles: Set<String>,
    val cefGameFolderExisting: Set<String>,
    val programHasLibcef: Boolean,
    /** The text of `Winlator/linux-bionic.env`, or null. */
    val debugEnvironment: String?,
    val externalStorage: String,
)
