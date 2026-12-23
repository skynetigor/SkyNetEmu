package com.skynetemu.games.beamng.earth

import android.content.Context
import android.os.Environment
import com.winlator.cmod.BuildConfig
import com.winlator.cmod.linux.LinuxPackages
import com.winlator.cmod.linux.LinuxRuntimeCatalog
import com.winlator.cmod.linux.LinuxSession
import java.io.File

/**
 * BeamNG.Earth's world server as a component of the app: where it is installed, whether it is there, and the catalog entry to install it from.
 * The package is the official x86-64 Linux build (a self-contained PyInstaller folder), repacked by the project's packaging tool, listed in the
 * component registry's `linux.json` under `companions`, downloaded once, checked against its SHA-256 before anything is unpacked, and installed
 * into the app's private storage ([LinuxPackages.KIND_COMPANION]); every shortcut shares the one copy. Nothing of it is in the APK.
 */
object EarthServerStore {
    /** The component ids are `beamng-earth-<version>`; the newest installed one is used. */
    const val ID_PREFIX = "beamng-earth-"

    /** The folder of the package that holds the program (the package is the folder `BeamNG.Earth/` and what it contains). */
    private const val PROGRAM_FOLDER = "BeamNG.Earth"
    private const val PROGRAM = "BeamNG.Earth"

    /**
     * A development catalog: a `linux.json`-shaped file with a `companions` list on shared storage, for a build that has no published entry
     * yet (its `url` may be a `file:` address; only a development build accepts one, and the package is checked against its SHA-256 all the same).
     */
    private const val DEV_CATALOG = "Winlator/earth-registry.json"

    class Installed(val id: String, val dir: File) {
        val version: String get() = id.removePrefix(ID_PREFIX)

        /** The x86-64 program the server starts from. */
        val program: File get() = File(File(dir, PROGRAM_FOLDER), PROGRAM)
    }

    /** Where every shortcut's map cache goes: the app's private storage, so it is never part of a game folder and goes with the app's data. */
    @JvmStatic
    fun cacheDir(context: Context): File = File(context.filesDir, "earth-cache")

    /** The server's scratch folder for named semaphores (see tools/linux-shim/sem.c); emptied at each start. */
    @JvmStatic
    fun semaphoreDir(context: Context): File = File(context.filesDir, "earth-sem")

    /** The newest installed server whose program is a complete x86-64 executable, or null. Reads the folder only. */
    @JvmStatic
    fun installed(context: Context): Installed? {
        val base = LinuxPackages.baseDir(context, LinuxPackages.KIND_COMPANION)
        val folders = base.listFiles { f -> f.isDirectory && f.name.startsWith(ID_PREFIX) } ?: return null
        return folders.map { Installed(it.name, it) }
            .filter { isRunnable(it.program) }
            .maxWithOrNull(compareBy<Installed>({ versionKey(it.version) }, { it.id }))
    }

    /** A file the server can be started from: the x86-64 program FEX runs (the installer unpacks only a package whose checksum matched). */
    private fun isRunnable(program: File): Boolean = program.isFile && LinuxSession.elfMachine(program) == 62

    /** `1.11.3-beta` as one number (up to four numeric parts, three digits each), so 1.11.3 sorts after 1.9.0. */
    private fun versionKey(version: String): Long {
        val parts = Regex("\\d+").findAll(version).map { it.value.toLongOrNull() ?: 0L }.take(4).toList()
        var key = 0L
        for (i in 0 until 4) key = key * 1000 + (parts.getOrElse(i) { 0L }.coerceAtMost(999L))
        return key
    }

    /**
     * The server packages that can be installed: the development catalog's (a development build only), then the published catalog's. Blocking
     * (it reads the registry): not for the main thread. Null when no catalog could be read.
     */
    @JvmStatic
    fun catalog(context: Context): List<LinuxRuntimeCatalog.Entry>? {
        val entries = ArrayList<LinuxRuntimeCatalog.Entry>()
        if (BuildConfig.LINUX_TEST_PROGRAMS) {
            val file = File(Environment.getExternalStorageDirectory(), DEV_CATALOG)
            if (file.isFile) LinuxRuntimeCatalog.parseCompanions(file.readText())?.let { entries.addAll(it) }
        }
        LinuxRuntimeCatalog.init(context)
        val published = LinuxRuntimeCatalog.fetchCompanions()
        if (published == null && entries.isEmpty()) return null
        published?.let { list -> entries.addAll(list.filter { p -> entries.none { it.id == p.id } }) }
        return entries.filter { it.id.startsWith(ID_PREFIX) }
    }

    /** The entry to install: the newest one whose id this store knows. */
    @JvmStatic
    fun newest(entries: List<LinuxRuntimeCatalog.Entry>?): LinuxRuntimeCatalog.Entry? = entries?.maxWithOrNull(compareBy<LinuxRuntimeCatalog.Entry>({ versionKey(it.version) }, { it.id }))
}
