package com.skynetemu.app.steamhost

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** One file of Valve's client that the host needs: its name inside the package, its size and its SHA-256, and where it goes in the runtime folder ([path], the name when not given). */
class RuntimeFile(val name: String, val size: Long, val sha256: String, val path: String = name)

/** The one Valve package this build of the app trusts, with what is taken out of it. Nothing is followed from Valve's live manifest: see [SteamWindowsRuntime]. */
class PinnedPackage(val url: String, val sha256: String, val size: Long, val files: List<RuntimeFile>, val label: String)

/**
 * The part of Valve's Windows Steam client that lets a game find a running, logged-on Steam: the client library `steamclient64.dll` (and `steamclient.dll` for
 * 32-bit games) with the two small libraries they load. Download the package of the Steam client that holds them (31 MB, from Valve's own server, never
 * bundled in the app), check it against the pinned SHA-256, and take only those files out (48 MB). The host program calls that library through
 * undocumented interfaces whose offsets are known for one build only, so the package and every file are pinned: a newer client is not used until it was tried.
 */
object SteamWindowsRuntime {
    /** The Windows client package of manifest version 1769731672 (2026-01-29): the build the host's interface offsets were tried against. */
    val PINNED = PinnedPackage(
        url = "https://client-update.steamstatic.com/bins_win32.zip.vz.9e2e9a682812cea461b510de33ccbe43ebe31067_31353717",
        sha256 = "699ff0c6cfbb9ea7a40db050903668f3076163016fd84bcaac7f4534367a9530",
        size = 31_353_717,
        label = "Steam client 1769731672",
        files = listOf(
            RuntimeFile("steamclient64.dll", 25_546_904, "71b391fe9f3e2006cbc81a5c75eef3eb4186012deabfdb2c8b7e8d4850ecf640"),
            RuntimeFile("tier0_s64.dll", 429_720, "af89cb6e94b20a5660d8f33427460fcd3b5e43e16b13372321d09cebab1288b8"),
            RuntimeFile("vstdlib_s64.dll", 486_040, "9bb287b195f0a246f68ea462371178d9a2ebc23b03df295606ef189910aee2d2"),
            RuntimeFile("Steam.dll", 524_952, "d9a06d104da9b119207125b61f590eee1618b1d1f84c7322e6202f0fe87b692a"),
            RuntimeFile("steamclient.dll", 20_812_952, "dd5cd49c4c7fa7187ae0c0d28cf0b1de234665d35ce1673d2b24b77c71250dab"),
            RuntimeFile("tier0_s.dll", 341_144, "a55dd102547933009247095a8bab8885f8e76aef12b423721490b4d259ab6a17"),
            RuntimeFile("vstdlib_s.dll", 597_144, "321d0c5dfd92baf5981dff354f49d582c6da412a41d4b1cccc0aa7b9e34c8f26"),
        ),
    )

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Puts the pinned runtime into [folder]. [download] fetches the package URL into a file (with resume, progress and the network in its own hands); the
 * installer only decides whether anything is needed, checks what came and unpacks it. Installed means every file is there with the right size and a
 * marker written after the SHA-256 of each was checked; a damaged or partial install is simply installed again.
 */
class SteamRuntimeInstaller(
    private val folder: File,
    private val pinned: PinnedPackage = SteamWindowsRuntime.PINNED,
    /** The marker file that says this package is installed; each package of one folder has its own. */
    private val markerName: String = ".installed",
    private val download: (url: String, target: File, progress: (Long, Long) -> Unit) -> Unit,
) {
    private val marker get() = File(folder, markerName)

    fun isInstalled(): Boolean =
        marker.isFile && marker.readText() == pinned.label && pinned.files.all { File(folder, it.path).let { f -> f.isFile && f.length() == it.size } }

    fun file(path: String): File = File(folder, path)

    /** Total bytes that [install] downloads. */
    val downloadSize: Long get() = pinned.size

    /** Downloads, verifies and unpacks. [progress] gets a fraction (0 to 1) and a short phase text. Throws [IOException] with a message for the person. Blocks. */
    @Throws(IOException::class)
    fun install(progress: (Float, String) -> Unit = { _, _ -> }) {
        if (isInstalled()) return
        folder.mkdirs()
        marker.delete()
        val packageFile = File(folder, "$markerName.package.part")
        try {
            if (!(packageFile.isFile && packageFile.length() == pinned.size && SteamWindowsRuntime.sha256(packageFile) == pinned.sha256)) {
                progress(0f, "Downloading")
                download(pinned.url, packageFile) { done, total -> progress(if (total > 0) 0.9f * done / total else 0f, "Downloading") }
                progress(0.9f, "Checking")
                if (packageFile.length() != pinned.size || SteamWindowsRuntime.sha256(packageFile) != pinned.sha256) {
                    packageFile.delete()
                    throw IOException("The Steam package from Valve is not the one this app expects. Nothing was installed.")
                }
            }
            progress(0.92f, "Unpacking")
            val wanted = pinned.files.associate { it.name to File(folder, it.path) }
            val found = VzPackage.extract(packageFile, wanted)
            for (file in pinned.files) {
                val target = File(folder, file.path)
                if (file.name !in found || target.length() != file.size || SteamWindowsRuntime.sha256(target) != file.sha256) {
                    for (f in pinned.files) File(folder, f.path).delete()
                    throw IOException("The unpacked file ${file.name} is not the one this app expects. Nothing was installed.")
                }
            }
            marker.writeText(pinned.label)
            progress(1f, "Done")
        } finally {
            // The package is only needed to unpack it.
            if (marker.isFile) packageFile.delete()
        }
    }

    fun remove() {
        marker.delete()
        for (f in pinned.files) File(folder, f.path).delete()
        File(folder, "$markerName.package.part").delete()
    }
}
