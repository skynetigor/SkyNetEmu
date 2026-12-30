package com.winlator.cmod.linux

import android.content.Context
import android.util.Log
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.launch.linux.SteamBridgeGames
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contents.ContainerConfigCatalog
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.steam.SteamContainer
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONException
import org.json.JSONObject

/**
 * Linux games run on Android's own C library ("bionic") without PRoot. A Steam game's shortcut made before that still says glibc and PRoot, and the session believes it: the
 * gamepad's channel, the renderer's driver and the save folder's paths follow the setting. Here such a shortcut gets what a new one has, when the game can run that way: it
 * starts without Steam, or the bridge starts it (a game with an adapter, or any other with a 64-bit program). A 32-bit game still runs on the glibc runtime and is left alone.
 */
object LinuxAndroidRoute {
    private const val TAG = "LinuxAndroidRoute"
    private val ROUTE = listOf(LinuxSession.EXTRA_NO_PROOT, LinuxBionicSession.EXTRA, LinuxDirectFexBridge.EXTRA)
    /** What else a preset for this route differs in from the old one for the same emulator: Turnip draws some of these games wrong with tiles. */
    private val TUNING = listOf(LinuxEmulatorSetup.EXTRA_TU_SYSMEM)
    private val EMULATOR = listOf(
        LinuxEmulator.EXTRA_EMULATOR, LinuxEmulator.EXTRA_ID, LinuxEmulator.EXTRA_PRESET, LinuxEmulator.EXTRA_ROOTFS, LinuxEmulator.EXTRA_FEX_PRESET, LinuxEmulator.EXTRA_FEX_THUNKS,
    )
    /** The shortcuts looked at and left alone, as they were then: the library reads them all the time. */
    private val leftAlone = ConcurrentHashMap<String, Long>()

    @JvmStatic
    fun usesAndroid(noProot: String, bionic: String): Boolean = noProot == "1" && bionic == "1"

    /** Moves [shortcut], a Steam game's, off glibc and PRoot when it can be; saves it. */
    @JvmStatic
    fun modernize(context: Context, container: Container, shortcut: Shortcut) {
        if (usesAndroid(shortcut.getExtra(LinuxSession.EXTRA_NO_PROOT), shortcut.getExtra(LinuxBionicSession.EXTRA))) return
        if (!LinuxShortcutDefaults.isOwn(shortcut)) return
        val stamp = shortcut.file.lastModified()
        if (leftAlone[shortcut.file.path] == stamp) return
        val changes = changes(context, container, shortcut)
        if (changes.isEmpty()) {
            leftAlone[shortcut.file.path] = stamp
            return
        }
        for ((key, value) in changes) shortcut.putExtra(key, value)
        shortcut.saveData()
        Log.i(TAG, "${File(shortcut.file.path).name}: glibc -> bionic, $changes")
    }

    private fun changes(context: Context, container: Container, shortcut: Shortcut): Map<String, String> {
        val profile = GameProfiles.resolve(context, container, shortcut)
        if (profile != null && profile.runsWithoutSteam()) return withoutSteam()
        val preferred = profile?.version?.preferredContainer
        val config = preferred?.let { ContainerConfigCatalog.get(context, it, false) }
        if (config == null || GameAdapters.steamBridgeGame(LinuxSession.steamAppId(shortcut.path)) == null) {
            val program = LinuxSession.hostFile(context, container, profile?.executableGuest ?: LinuxSession.steamGameProgram(context, container, shortcut))
            if (program == null || SteamBridgeGames.program(program) == null) return emptyMap()
            val defaults = SteamContainer.defaults(context, false)
            return withoutPreset(shortcut::getExtra, LinuxEmulator.list(context, LinuxEmulator.FEX).firstOrNull()?.id ?: defaults.fex, defaults.rootfs)
        }
        return try {
            val data = JSONObject(ContainerConfigCatalog.profileText(context, config, false) ?: return emptyMap()).getJSONObject("container")
            withPreset(shortcut::getExtra, preferred, LinuxShortcutDefaults.fromData(context, ContainerManager(context), data))
        } catch (e: JSONException) {
            Log.w(TAG, "Bad preset $preferred", e)
            emptyMap()
        }
    }

    /** A game that starts its own program: the session runs it on Android's libraries already, only its settings do not say so. */
    @JvmStatic
    fun withoutSteam(): Map<String, String> = mapOf(LinuxSession.EXTRA_NO_PROOT to "1", LinuxBionicSession.EXTRA to "1")

    /** A 64-bit game nothing is known of: FEX with x86's memory order kept, which is slower and what most of the tested games need. Its own FEX settings stay. */
    @JvmStatic
    fun withoutPreset(extra: (String) -> String, fex: String, rootfs: String): Map<String, String> {
        val changes = LinkedHashMap<String, String>()
        for (key in ROUTE + TUNING) changes[key] = "1"
        if (extra(LinuxEmulator.EXTRA_EMULATOR) != LinuxEmulator.FEX) {
            changes[LinuxEmulator.EXTRA_EMULATOR] = LinuxEmulator.FEX
            changes[LinuxEmulator.EXTRA_ID] = fex
        }
        if (extra(LinuxEmulator.EXTRA_ROOTFS).isEmpty()) changes[LinuxEmulator.EXTRA_ROOTFS] = rootfs
        val variables = EnvVars("FEX_TSOENABLED=1")
        variables.putAll(extra(LinuxLaunchOptions.EXTRA_ENV_VARS))
        changes[LinuxLaunchOptions.EXTRA_ENV_VARS] = variables.toString()
        return changes
    }

    /**
     * A game an adapter starts: the route of its [preset] and the variables the preset has and the shortcut does not. The emulator's own settings stay when it is the preset's
     * emulator, else they are the preset's too. Nothing when the preset is not for this route itself.
     */
    @JvmStatic
    fun withPreset(extra: (String) -> String, presetId: String, preset: Map<String, String>): Map<String, String> {
        if (!usesAndroid(preset[LinuxSession.EXTRA_NO_PROOT].orEmpty(), preset[LinuxBionicSession.EXTRA].orEmpty())) return emptyMap()
        val keys = ROUTE + TUNING + if (extra(LinuxEmulator.EXTRA_EMULATOR) == preset[LinuxEmulator.EXTRA_EMULATOR]) emptyList() else EMULATOR
        val changes = LinkedHashMap<String, String>()
        for (key in keys) preset[key]?.let { changes[key] = it }
        val variables = EnvVars(preset[LinuxLaunchOptions.EXTRA_ENV_VARS].orEmpty())
        variables.putAll(extra(LinuxLaunchOptions.EXTRA_ENV_VARS))
        changes[LinuxLaunchOptions.EXTRA_ENV_VARS] = variables.toString()
        changes["containerConfig"] = presetId
        return changes
    }
}
