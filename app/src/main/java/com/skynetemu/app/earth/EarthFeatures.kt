package com.skynetemu.app.earth

import android.app.ActivityManager
import android.content.Context
import com.skynetemu.app.features.BeamMpFeatures
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.MultiplayerSupport
import com.skynetemu.core.api.features.Support
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxEmulator

/** BeamNG.Earth's rules and the helpers the editor and the launch ask instead of knowing them. */
object EarthFeatures {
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

    /** The switch of a shortcut: "1" in its extra. Reading changes nothing. */
    @JvmStatic
    fun enabled(shortcut: Shortcut?): Boolean = shortcut?.getExtra(EarthFeature.EXTRA) == "1"

    /** The shortcut's map cache size in GB: its own choice when it is one of [CACHE_CHOICES], else [DEFAULT_CACHE_GB]. */
    @JvmStatic
    fun cacheGb(shortcut: Shortcut?): Int =
        shortcut?.getExtra(EarthFeature.EXTRA_CACHE_GB)?.toIntOrNull()?.takeIf { it in CACHE_CHOICES } ?: DEFAULT_CACHE_GB

    /** Free internal storage the feature wants before it is turned on: the server when it is not installed yet, the cache, and a margin. */
    @JvmStatic
    fun requiredFreeBytes(cacheGb: Int, componentInstalled: Boolean): Long =
        (if (componentInstalled) 0L else COMPONENT_BYTES) + cacheGb * 1024L * 1024L * 1024L + HEADROOM_BYTES

    /**
     * What the game's adapter says about BeamNG.Earth for the program the shortcut starts, read from the game's files (call off the UI thread).
     * A Steam game that is started through the Steam client is not started as a program the server could be paired with.
     */
    @JvmStatic
    fun gameSupport(context: Context, container: Container, shortcut: Shortcut, profile: GameProfiles.Effective?): MultiplayerSupport {
        val program = BeamMpFeatures.programOf(context, container, shortcut, profile) ?: return MultiplayerSupport.NotOffered
        val adapter = GameAdapters.forLinuxProgram(program.path) ?: return MultiplayerSupport.NotOffered
        val support = adapter.streamedWorldSupport(context, program)
        if (support is MultiplayerSupport.Available && shortcut.isSteamGame && profile?.runsWithoutSteam() != true)
            return MultiplayerSupport.Unavailable("BeamNG.Earth needs \"Launch without Steam\" to be on in the game profile.")
        return support
    }

    /** What the device and the shortcut offer, read once (the editor reads them off the UI thread; the launch reads them again). */
    data class Facts(
        val game: MultiplayerSupport,
        /** The shortcut's effective x86 emulator ([LinuxEmulator.choice]). */
        val emulatorChoice: String,
        /** Whether the shortcut runs on Android's own C library without PRoot (the direct FEX route). */
        val directRoute: Boolean,
        val rootfsInstalled: Boolean,
        val beamMpOn: Boolean,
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
            MultiplayerSupport.NotOffered -> return Support.Unsupported("This game has no streamed world.")
            is MultiplayerSupport.Unavailable -> return Support.Unsupported(game.reason)
            is MultiplayerSupport.Available -> {}
        }
        if (f.beamMpOn)
            return Support.Unsupported("BeamMP is on for this shortcut. BeamNG.Earth and BeamMP cannot run together yet: turn BeamMP off first.")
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

    /** Reads the game and the shortcut's route the way the editor does not (a launch has no editor state): from the container and the shortcut. */
    @JvmStatic
    fun directRoute(container: Container): Boolean = com.winlator.cmod.linux.LinuxBionicSession.enabled(container)

    private fun gb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}
