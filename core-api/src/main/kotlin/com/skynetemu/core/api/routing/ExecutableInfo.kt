package com.skynetemu.core.api.routing

/** What a picked file is, judged by its first bytes only. */
enum class ExecutableFormat {
    /** DOS/PE image (an `.exe` or a DLL). */
    PE,

    /** ELF image. */
    ELF,

    /** Starts with `#!`. */
    SCRIPT,

    /** Readable but none of the above. */
    OTHER,

    /** Not there, or not readable. */
    MISSING,
}

/** Machine type the image was built for. */
enum class CpuArchitecture {
    X86,
    X86_64,
    ARM64,

    /** PE machine type ARM64EC (a pure ARM64EC image). Hybrid images that report plain ARM64 cannot be told apart from the header alone. */
    ARM64EC,

    /** PE machine type ARM64X (a hybrid image with two views). */
    ARM64X,
    UNKNOWN,
}

/** PE subsystem field of the optional header. */
enum class PeSubsystem { UNKNOWN, NATIVE, GUI, CONSOLE, OTHER }

/** Which C library an ELF image asks for, derived from its program interpreter (PT_INTERP). */
enum class LibcFlavor {
    /** Not an ELF image. */
    NOT_ELF,

    /** An ELF image without an interpreter (statically linked). */
    STATIC,

    /** The platform's own loader (`/system/bin/linker*`): the image was built for the Android C library. */
    BIONIC,

    /** A GNU loader (`ld-...so`, `ld64.so`). */
    GLIBC,
    MUSL,

    /** Has an interpreter that is none of the above, or the interpreter could not be read within the header bytes. */
    UNKNOWN,
}

/**
 * Facts about where the file lies, supplied by the caller (this module does no I/O).
 *
 * @param path the picked path with `/` separators, as given
 * @param onSharedStorage the path is on shared (FUSE) storage
 * @param insideManagedLibrary the path is inside a library folder the app manages for a store client
 */
data class LocationFacts(
    val path: String = "",
    val onSharedStorage: Boolean = false,
    val insideManagedLibrary: Boolean = false,
)

/**
 * The result of [ExecutableProbe.parse]: everything a routing rule may look at, nothing that needs more than the header bytes.
 *
 * @param bits 32 or 64 (PE32 / PE32+, ELF class), 0 when unknown
 * @param interpreter PT_INTERP of an ELF image, or null
 * @param scriptInterpreter the text after `#!` of a script (first line, trimmed), or null
 * @param isLibrary a PE image with the DLL flag (not a program)
 * @param notes why a field is unknown (truncated header, damaged field); for logs and tests, never for decisions
 */
data class ExecutableInfo(
    val fileName: String,
    val format: ExecutableFormat,
    val architecture: CpuArchitecture = CpuArchitecture.UNKNOWN,
    val bits: Int = 0,
    val subsystem: PeSubsystem = PeSubsystem.UNKNOWN,
    val interpreter: String? = null,
    val libc: LibcFlavor = LibcFlavor.NOT_ELF,
    val scriptInterpreter: String? = null,
    val isLibrary: Boolean = false,
    val location: LocationFacts = LocationFacts(),
    val notes: List<String> = emptyList(),
) {
    /** Lower-case file extension without the dot, or "". */
    val extension: String
        get() {
            val dot = fileName.lastIndexOf('.')
            return if (dot <= 0 || dot == fileName.length - 1) "" else fileName.substring(dot + 1).lowercase()
        }
}
