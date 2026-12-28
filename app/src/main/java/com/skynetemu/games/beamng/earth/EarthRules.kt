package com.skynetemu.games.beamng.earth

import android.app.ActivityManager
import android.content.Context
import com.skynetemu.app.games.GameEditorBase
import com.skynetemu.app.games.GameEditorLive
import com.skynetemu.app.games.GameFeatureHost
import com.skynetemu.app.games.GameFeatureValues
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.beamng.BeamNgSupport
import com.skynetemu.games.beamng.BeamNgUserFolder
import com.skynetemu.games.beamng.ModFootprint
import com.skynetemu.core.api.features.Support
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxBionicSession
import com.winlator.cmod.linux.LinuxDirectFexBridge
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxProot
import com.winlator.cmod.linux.LinuxRootfs
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.LinuxShortcutDefaults
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/** BeamNG.Earth's rules and the helpers the editor and the launch ask instead of knowing them. */
object EarthRules {
    /**
     * What the BeamNG.Earth server leaves in the game's user folder, as found on the tablet (2026-12-25): the unpacked mod `mods/unpacked/beamng_earth`
     * (about 210 MB, with the textures generated at install; shared by the Linux and Windows shortcuts), and in each system's own user folder the level it
     * writes (`levels/beamng_earth`), the generated tiles and textures (`temp/beamngEarth`, about 800 MB after a session) and the mod's working files
     * (`temp/beamngearth`), plus the registry entry of the mod (its path ends in a slash). The mod's settings files (`settings/beamngearth*.json`, such
     * as the last position and the places), the server's own download and its map cache are the user's data or belong to the app, and stay.
     */
    val FOOTPRINT = ModFootprint(
        trees = listOf("mods/unpacked/beamng_earth", "levels/beamng_earth", "temp/beamngEarth", "temp/beamngearth"),
        registryPaths = listOf("/mods/unpacked/beamng_earth"),
    )

    /** The map cache sizes the editor offers (GB), and the one a shortcut without a choice gets. */
    val CACHE_CHOICES = listOf(2, 5, 10, 20)
    const val DEFAULT_CACHE_GB = 5

    /**
     * Whole-device RAM the feature needs. The server (a Python program under an emulator) takes up to about 3 to 4 GB and the game another 4;
     * a phone sold as 12 GB reports about 11 GB, so the rule is 10.5 GiB.
     */
    private const val MIN_RAM_BYTES = 10_752L * 1024 * 1024

    /** The unpacked server (about 460 MB, rounded up) and the free space kept clear beside the cache. */
    private const val COMPONENT_BYTES = 500L * 1024 * 1024
    private const val HEADROOM_BYTES = 1024L * 1024 * 1024

    /** The shortcut's map cache size in GB: its own choice when it is one of [CACHE_CHOICES], else [DEFAULT_CACHE_GB]. */
    @JvmStatic
    fun cacheGb(shortcut: Shortcut?): Int =
        shortcut?.getExtra(EarthFeature.EXTRA_CACHE_GB)?.toIntOrNull()?.takeIf { it in CACHE_CHOICES } ?: DEFAULT_CACHE_GB

    /** The same from the values the editor is changing. */
    @JvmStatic
    fun cacheGb(values: GameFeatureValues): Int = values[EarthFeature.EXTRA_CACHE_GB]?.toIntOrNull()?.takeIf { it in CACHE_CHOICES } ?: DEFAULT_CACHE_GB

    /** Free internal storage the feature wants before it is turned on: the server when it is not installed yet, the cache, and a margin. */
    @JvmStatic
    fun requiredFreeBytes(cacheGb: Int, componentInstalled: Boolean): Long =
        (if (componentInstalled) 0L else COMPONENT_BYTES) + cacheGb * 1024L * 1024L * 1024L + HEADROOM_BYTES

    /** What the device and the shortcut offer, read once (the editor reads them off the UI thread; the launch reads them again). */
    data class Facts(
        val game: BeamNgSupport,
        /** The shortcut's effective x86 emulator ([LinuxEmulator.choice]). */
        val emulatorChoice: String,
        /** Whether the shortcut runs on Android's own C library without PRoot (the direct FEX route). */
        val directRoute: Boolean,
        val rootfsInstalled: Boolean,
        val ramBytes: Long,
        val freeBytes: Long,
        val cacheGb: Int,
        val componentInstalled: Boolean,
    )

    /** The device's total RAM and the free space of the app's internal storage. */
    @JvmStatic
    fun deviceBytes(context: Context): Pair<Long, Long> {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.totalMem to context.filesDir.usableSpace
    }

    /** Whether the switch can be turned on, with the one-line reason when it cannot. An "on" switch can always be turned off. */
    @JvmStatic
    fun support(f: Facts): Support {
        when (val game = f.game) {
            BeamNgSupport.NotOffered -> return Support.Unsupported("This game has no streamed world.")
            is BeamNgSupport.Unavailable -> return Support.Unsupported(game.reason)
            is BeamNgSupport.Available -> {}
        }
        if (f.emulatorChoice != LinuxEmulator.FEX)
            return Support.Unsupported("BeamNG.Earth runs its server through FEX (choose FEX as this shortcut's x86 emulator).")
        if (!f.directRoute)
            return Support.Unsupported("BeamNG.Earth needs the shortcut to run through FEX on Android's own C library, without PRoot (the shortcut's Runtime and emulation settings).")
        if (!f.rootfsInstalled)
            return Support.Unsupported("BeamNG.Earth's server runs in FEX's x86-64 root filesystem, which is not installed (Components, Linux Root filesystem).")
        if (f.ramBytes in 1 until MIN_RAM_BYTES)
            return Support.Unsupported("BeamNG.Earth needs a device with 12 GB of RAM or more (the server uses 3 to 4 GB beside the game); this one has ${gb(f.ramBytes)}.")
        val need = requiredFreeBytes(f.cacheGb, f.componentInstalled)
        if (f.freeBytes < need)
            return Support.Unsupported("BeamNG.Earth needs ${gb(need)} of free storage (${if (f.componentInstalled) "" else "0.5 GB for the server, "}${f.cacheGb} GB of map cache and 1 GB to spare); this device has ${gb(f.freeBytes)}.")
        return Support.Supported
    }

    /**
     * Where the world server runs when the game is a Windows program: the server is a Linux program, so a Windows session borrows the Linux side
     * of the app. [container] is a Linux container with the settings a shortcut would give the server (FEX on Android's own C library, no PRoot),
     * [runtime] and [rootfs] the Linux runtime and FEX's x86-64 root filesystem it uses.
     */
    class ServerHost(val container: Container, val runtime: LinuxRuntime.Installed, val rootfs: LinuxRootfs.Installed)

    /** [ServerHost] when the app has what the server needs, otherwise the one-line reason it has not. */
    sealed interface HostResult {
        class Found(val host: ServerHost) : HostResult
        class Missing(val reason: String) : HostResult
    }

    /** Builds the server's host from the app's Linux containers, runtimes and FEX builds (reads files; call off the UI thread). Nothing is saved. */
    @JvmStatic
    fun serverHost(context: Context): HostResult {
        val linux = com.skynetemu.app.platform.AppPlatforms.steam().containers().find(ContainerManager(context))
            ?: return HostResult.Missing("BeamNG.Earth's server is a Linux program: it needs the app's Linux container (Components, Linux Runtime).")
        val fex = LinuxEmulator.list(context, LinuxEmulator.FEX).firstOrNull()
            ?: return HostResult.Missing("BeamNG.Earth's server runs through FEX, which is not installed (Components, Linux emulators).")
        val rootfs = LinuxRootfs.resolve(context, linux) ?: LinuxRootfs.list(context).firstOrNull()
            ?: return HostResult.Missing("BeamNG.Earth's server runs in FEX's x86-64 root filesystem, which is not installed (Components, Linux Root filesystem).")
        val values = LinkedHashMap(LinuxShortcutDefaults.of(context, linux))
        values[LinuxEmulator.EXTRA_EMULATOR] = LinuxEmulator.FEX
        values[LinuxEmulator.EXTRA_ID] = fex.id
        values[LinuxEmulator.EXTRA_ROOTFS] = rootfs.id
        values[LinuxBionicSession.EXTRA] = "1"
        values[LinuxSession.EXTRA_NO_PROOT] = "1"
        values[LinuxDirectFexBridge.EXTRA] = "1"
        values[LinuxProot.EXTRA] = "runtime"
        val derived = linux.copyWithExtras(values)
        val runtime = LinuxRuntime.resolve(context, derived) ?: LinuxRuntime.listInstalled(context).firstOrNull()
            ?: return HostResult.Missing("The Linux runtime is not installed (Components, Linux Runtime).")
        derived.setLinuxRuntime(runtime.id)
        return HostResult.Found(ServerHost(derived, runtime, rootfs))
    }

    /** A Linux shortcut: the game's answer for the program the shortcut starts; null when the program is not offered the feature. */
    @JvmStatic
    fun linuxRead(base: GameEditorBase): EarthRead? {
        val program = GameFeatureHost.linuxProgramOf(base.context, base.container, base.shortcut, base.profile) ?: return null
        val game = BeamNgAdapter.linuxStreamedWorldSupport(base.context, program)
        if (game == BeamNgSupport.NotOffered) return null
        val (ram, free) = deviceBytes(base.context)
        return EarthRead(game, EarthServerStore.installed(base.context) != null, ram, free)
    }

    /** Whether the switch can be turned on, on a Linux shortcut, from what [linuxRead] found and the editor's state now. */
    @JvmStatic
    fun linuxSupport(read: EarthRead, live: GameEditorLive, values: GameFeatureValues): Support = support(
        Facts(read.game, live.emulatorChoice, live.directRoute, live.rootfsInstalled, read.ramBytes, read.freeBytes, cacheGb(values), read.installed)
    )

    /**
     * A Windows shortcut: the game must be of a version Earth accepts ([EarthGameVersion]), the server needs the game's user folder (the game
     * profile sets it with `-userpath`), and the app must have a Linux host for the server.
     */
    @JvmStatic
    fun windowsRead(base: GameEditorBase): EarthRead {
        val context = base.context
        val (ram, free) = deviceBytes(context)
        val installed = EarthServerStore.installed(context) != null
        val unix = GameFolder.unixExePath(ImageFs.find(context), base.container, base.shortcut.path)
            ?: return EarthRead(BeamNgSupport.NotOffered, installed, ram, free, "The game's program could not be found.")
        val game = BeamNgAdapter.windowsStreamedWorldSupport(context, File(unix))
        val block = when {
            game is BeamNgSupport.Available &&
                BeamNgUserFolder.ARGUMENT !in WindowsLaunchPlan.parseArguments(base.shortcut.getExtra("execArgs")) &&
                GameProfiles.resolve(context, base.container, base.shortcut)?.userData == null ->
                "BeamNG.Earth needs the game's user folder: use the BeamNG.drive game profile, which sets it, or add -userpath to the launch options."
            else -> (serverHost(context) as? HostResult.Missing)?.reason
        }
        return EarthRead(game, installed, ram, free, block)
    }

    @JvmStatic
    fun windowsSupport(read: EarthRead, values: GameFeatureValues): Support {
        read.windowsBlock?.let { return Support.Unsupported(it) }
        return support(Facts(read.game, LinuxEmulator.FEX, true, true, read.ramBytes, read.freeBytes, cacheGb(values), read.installed))
    }

    /** Reads the game and the shortcut's route the way the editor does not (a launch has no editor state): from the container and the shortcut. */
    @JvmStatic
    fun directRoute(container: Container): Boolean = com.winlator.cmod.linux.LinuxBionicSession.enabled(container)

    private fun gb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

/**
 * What the editor reads for BeamNG.Earth (blocking, off the UI thread): what the game's files say, whether the server is installed, the device's
 * RAM and free storage and, for a Windows shortcut, the first thing that blocks the switch whatever the rest ([windowsBlock]).
 */
class EarthRead(
    val game: BeamNgSupport,
    val installed: Boolean,
    val ramBytes: Long,
    val freeBytes: Long,
    val windowsBlock: String? = null,
)
