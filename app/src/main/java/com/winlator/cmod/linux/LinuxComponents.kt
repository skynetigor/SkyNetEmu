package com.winlator.cmod.linux

import android.content.Context
import android.util.Log
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.steam.SteamContainer
import java.io.File
import java.io.IOException

/**
 * What a Linux program needs installed before it can start: the runtime, the Vulkan driver, the x86 emulator and its root filesystem that its settings name. Settings can name a
 * build that is not on the device (a game's recommended ones are written into a shortcut wherever it is made), so this is checked, and the rest downloaded, when a Steam game's
 * setup is made and again before every start.
 */
object LinuxComponents {
    /** One thing that is missing. [id] is the build the settings name, "" for any. */
    class Missing(val kind: String, val id: String, val emulator: String? = null) {
        /** Without its own driver a program runs on the runtime's. */
        val optional: Boolean get() = kind == LinuxPackages.KIND_DRIVER
    }

    private const val TAG = "LinuxComponents"
    private const val X86 = 3
    private const val ARM64 = 183

    /**
     * The emulator parts a program lacks: [LinuxPackages.KIND_EMULATOR] and [LinuxPackages.KIND_ROOTFS] by the emulator that needs them. A 32-bit x86 program ([machine] 3) is
     * always FEX's, an ARM64 one needs none, and one that cannot be told is taken for x86-64.
     * @param choice the emulator of the settings; [ready] and [rootfsReady] whether the build and root filesystem of the settings are there, [anyFex] and [anyRootfs] whether any is
     */
    @JvmStatic
    fun emulatorParts(machine: Int, choice: String, ready: Boolean, rootfsReady: Boolean, anyFex: Boolean, anyRootfs: Boolean): List<Pair<String, String>> {
        if (machine == ARM64) return emptyList()
        val emulator = if (machine == X86) LinuxEmulator.FEX else choice
        if (emulator == LinuxEmulator.NONE) return emptyList()
        val hasBuild = ready && choice == emulator || machine == X86 && anyFex
        val hasRootfs = emulator == LinuxEmulator.BOX64 || rootfsReady || machine == X86 && anyRootfs
        return listOfNotNull(
            (LinuxPackages.KIND_EMULATOR to emulator).takeIf { !hasBuild },
            (LinuxPackages.KIND_ROOTFS to emulator).takeIf { !hasRootfs },
        )
    }

    /** What is missing to start [shortcut] (null: the container's desktop). Looks at the disk only. */
    @JvmStatic
    fun missing(context: Context, container: Container, shortcut: Shortcut?): List<Missing> {
        val setup = LinuxEmulatorSetup.of(container, shortcut)
        val result = ArrayList<Missing>()
        if (LinuxRuntime.resolve(context, setup) == null) result += Missing(LinuxPackages.KIND_RUNTIME, setup.linuxRuntime.orEmpty())
        val driver = LinuxDriverManager.resolve(context, setup.getExtra(LinuxDriverManager.EXTRA_DRIVER))
        if (!driver.isNullOrEmpty() && !LinuxDriverManager.isInstalled(context, driver)) result += Missing(LinuxPackages.KIND_DRIVER, driver)
        if (shortcut == null) return result

        val choice = LinuxEmulator.choice(setup)
        val ready = LinuxEmulator.resolve(context, setup) != null
        val rootfsReady = LinuxRootfs.resolve(context, setup) != null
        val anyFex = LinuxEmulator.list(context, LinuxEmulator.FEX).isNotEmpty()
        val anyRootfs = LinuxRootfs.list(context).isNotEmpty()
        fun parts(machine: Int) = emulatorParts(machine, choice, ready, rootfsReady, anyFex, anyRootfs)
        // Finding the program reads the game's folder: only when it can make a difference.
        if (parts(X86).isEmpty() && parts(-1).isEmpty()) return result
        for ((kind, emulator) in parts(machine(context, container, shortcut))) {
            val named = if (kind == LinuxPackages.KIND_ROOTFS) setup.getExtra(LinuxEmulator.EXTRA_ROOTFS) else if (emulator == choice) setup.getExtra(LinuxEmulator.EXTRA_ID) else ""
            result += Missing(kind, named, emulator)
        }
        return result
    }

    private fun machine(context: Context, container: Container, shortcut: Shortcut): Int {
        val path = shortcut.path ?: return -1
        if (!LinuxSession.isSteamGame(path)) return LinuxSession.elfMachine(LinuxSession.hostFile(context, container, path))
        val program = GameProfiles.resolve(context, container, shortcut)?.executableGuest ?: LinuxSession.steamGameProgram(context, container, shortcut)
        return LinuxSession.elfMachine(LinuxSession.hostFile(context, container, program))
    }

    /**
     * Downloads and installs what [missing] finds. Blocks. A build the settings do not name, or that is no longer offered, is replaced by one that is installed or the recommended
     * one, which is then written into the settings.
     * @throws IOException with what to tell the person when the program could not start without it
     */
    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    fun install(context: Context, container: Container, shortcut: Shortcut?, progress: (text: String, percent: Int) -> Unit) {
        for (part in missing(context, container, shortcut)) {
            try {
                val installed = install(context, part, progress)
                if (installed != part.id && !part.optional) use(container, shortcut, part, installed)
            } catch (e: IOException) {
                if (!part.optional || e.message == LinuxRuntimeInstaller.CANCELLED) throw e
                Log.w(TAG, "Going on without the driver ${part.id}: ${e.message}")
            }
        }
    }

    /** Returns the id of what is installed now. */
    private fun install(context: Context, part: Missing, progress: (String, Int) -> Unit): String {
        val catalog = when (part.kind) {
            LinuxPackages.KIND_RUNTIME -> LinuxRuntimeCatalog.fetch()
            LinuxPackages.KIND_DRIVER -> LinuxRuntimeCatalog.fetchDrivers()
            LinuxPackages.KIND_ROOTFS -> LinuxRuntimeCatalog.fetchRootfs()
            else -> LinuxRuntimeCatalog.fetchEmulators()?.filter { it.emulator == part.emulator }
        }
        var entry = catalog?.firstOrNull { it.id == part.id }
        if (entry == null && !part.optional && (part.id.isEmpty() || catalog != null)) {
            installed(context, part)?.let { return it }
            val preferred = preferred(context, part)
            entry = catalog?.let { list -> list.firstOrNull { it.id == preferred } ?: list.firstOrNull() }
        }
        val what = label(part)
        if (entry == null) throw IOException(
            if (catalog == null) "This game needs $what, which is not downloaded yet. Connect to the internet and try again."
            else "This game needs $what, which cannot be downloaded any more. Choose another one in the game's settings.")
        Log.i(TAG, "Installing ${entry.id} (${entry.size shr 20} MB)")
        val name = entry.name
        val error = LinuxRuntimeInstaller.install(context, entry) { phase, percent ->
            progress("${action(phase)} $name", percent)
        }
        if (error == LinuxRuntimeInstaller.CANCELLED) throw IOException(error)
        if (error != null) throw IOException("$name, which this game needs, could not be installed: $error.")
        return entry.id
    }

    fun action(phase: LinuxRuntimeInstaller.Phase): String = when (phase) {
        LinuxRuntimeInstaller.Phase.DOWNLOAD -> "Downloading"
        LinuxRuntimeInstaller.Phase.VERIFY -> "Checking"
        else -> "Unpacking"
    }

    private fun label(part: Missing): String = when (part.kind) {
        LinuxPackages.KIND_RUNTIME -> "the Linux runtime"
        LinuxPackages.KIND_DRIVER -> "a graphics driver"
        LinuxPackages.KIND_ROOTFS -> "the x86 Linux files"
        else -> "an x86 emulator"
    } + if (part.id.isEmpty()) "" else " (${part.id})"

    private fun installed(context: Context, part: Missing): String? = when (part.kind) {
        LinuxPackages.KIND_RUNTIME -> LinuxRuntime.listInstalled(context).firstOrNull()?.id
        LinuxPackages.KIND_ROOTFS -> LinuxRootfs.list(context).firstOrNull()?.id
        else -> LinuxEmulator.list(context, part.emulator).firstOrNull()?.id
    }

    private fun preferred(context: Context, part: Missing): String {
        val defaults = SteamContainer.defaults(context, false)
        return when (part.kind) {
            LinuxPackages.KIND_RUNTIME -> defaults.runtime
            LinuxPackages.KIND_ROOTFS -> defaults.rootfs
            else -> if (part.emulator == LinuxEmulator.FEX) defaults.fex else defaults.emulator
        }
    }

    private fun use(container: Container, shortcut: Shortcut?, part: Missing, id: String) {
        // FEX for a 32-bit program of a Box64 shortcut is found by itself.
        if (shortcut != null && part.kind == LinuxPackages.KIND_EMULATOR && part.emulator != LinuxEmulator.choice(LinuxEmulatorSetup.of(container, shortcut))) return
        Log.i(TAG, "${part.id.ifEmpty { "Any " + part.kind }} -> $id")
        if (shortcut == null) {
            container.linuxRuntime = id
            container.saveData()
            return
        }
        // Read again: its file can have changed while the download ran.
        for (target in listOf(shortcut, Shortcut(container, File(shortcut.file.path)))) {
            target.putExtra(when (part.kind) {
                LinuxPackages.KIND_RUNTIME -> LinuxShortcutDefaults.RUNTIME
                LinuxPackages.KIND_ROOTFS -> LinuxEmulator.EXTRA_ROOTFS
                else -> LinuxEmulator.EXTRA_ID
            }, id)
            if (target !== shortcut) target.saveData()
        }
    }
}
