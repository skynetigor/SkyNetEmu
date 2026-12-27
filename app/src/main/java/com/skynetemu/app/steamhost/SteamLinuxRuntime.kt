package com.skynetemu.app.steamhost

import java.io.File
import java.io.IOException

/**
 * The part of Valve's Linux Steam client that lets a Linux game find a running, logged-on Steam (see [SteamWindowsRuntime] for the idea): both packages are of
 * Valve's ARM64 client manifest `steam_client_linuxarm64`, version 1797911173, so the host and the games' copy of the library are the same build.
 * - the host's library (`steamclient.so` of the ARM64 client with `libtier0_s.so` and `libvstdlib_s.so`), 69 MB to download, 52 MB on disk;
 * - the games' copies of `steamclient.so` (x86-64 for 64-bit games, i386 for 32-bit ones, run by FEX), 27 MB to download, 111 MB on disk. They need nothing
 *   but the C library.
 */
object SteamLinuxRuntime {
    /** The folders of the runtime, as the games and the host find them under `~/.steam/sdk*`. */
    const val ARM64 = "arm64"
    const val X64 = "x64"
    const val X86 = "x86"

    val HOST = PinnedPackage(
        url = "https://client-update.steamstatic.com/bins_linuxarm64_linuxarm64.zip.vz.f16f453cea4583691fa453054130eb9058bc205a_69286479",
        sha256 = "0709212a8ca9232df788a8daefd68a140aac2ffcf05c3e4f5506dbb971e6d985",
        size = 69_286_479,
        label = "Steam client linuxarm64 1797911173 (host)",
        files = listOf(
            RuntimeFile("steamrtarm64/steamclient.so", 51_286_592, "855b6416e85c9f9c8ff6abb85389806c9a36e60c34058bb0678644cddc8c4276", "$ARM64/steamclient.so"),
            RuntimeFile("steamrtarm64/libtier0_s.so", 373_976, "c62a65e0eeb982d600de903835addd1cd3de19a9a9936e810244165380250b03", "$ARM64/libtier0_s.so"),
            RuntimeFile("steamrtarm64/libvstdlib_s.so", 1_245_664, "f994af695f9ccc77e1d9f8850e86d48ea32a8f3dd2e9f2d3e5c13f946d48d792", "$ARM64/libvstdlib_s.so"),
        ),
    )

    val GAMES = PinnedPackage(
        url = "https://client-update.steamstatic.com/bins_sdk_linuxarm64.zip.vz.af06a4b75323c98674a43bf258f1647fa3cf272d_26692780",
        sha256 = "1238be673bcef881438bbf00c340464fa4b7b06d5ecc4822f3a7cd6f313485e3",
        size = 26_692_780,
        label = "Steam client linuxarm64 1797911173 (games)",
        files = listOf(
            RuntimeFile("linux64/steamclient.so", 54_919_112, "3fb3f98c04a068994e6532ac57ed66eced63eb5f67b0f8cdd7cf5ffb9fbb9eb8", "$X64/steamclient.so"),
            RuntimeFile("linux32/steamclient.so", 56_453_568, "b8a3f296626995459bdce9e9b3e223323f2b16f96da4db7de47f143de4698bbf", "$X86/steamclient.so"),
        ),
    )
}

/** The two installers of the Linux runtime as one: installed when both are, and installing runs the one that is missing. */
class SteamLinuxRuntimeInstaller(
    private val folder: File,
    download: (url: String, target: File, progress: (Long, Long) -> Unit) -> Unit,
) {
    private val host = SteamRuntimeInstaller(folder, SteamLinuxRuntime.HOST, ".installed-host", download)
    private val games = SteamRuntimeInstaller(folder, SteamLinuxRuntime.GAMES, ".installed-games", download)

    fun isInstalled() = host.isInstalled() && games.isInstalled()

    val downloadSize: Long get() = (if (host.isInstalled()) 0 else host.downloadSize) + (if (games.isInstalled()) 0 else games.downloadSize)

    /** The installed file at [path] (`arm64/steamclient.so`, `x64/steamclient.so`, ...). */
    fun file(path: String): File = File(folder, path)

    /** Every installed file, for staging. */
    fun files(): List<File> = (SteamLinuxRuntime.HOST.files + SteamLinuxRuntime.GAMES.files).map { file(it.path) }

    @Throws(IOException::class)
    fun install(progress: (Float, String) -> Unit = { _, _ -> }) {
        // The host library is the bigger part of the download: two thirds of the bar, the games' libraries the rest.
        if (!host.isInstalled()) host.install { f, p -> progress(f * 0.72f, p) }
        if (!games.isInstalled()) games.install { f, p -> progress(0.72f + f * 0.28f, p) }
        progress(1f, "Done")
    }
}
