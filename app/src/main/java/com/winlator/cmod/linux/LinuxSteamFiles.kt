package com.winlator.cmod.linux

import com.skynetemu.app.launch.PlanExecutor
import com.skynetemu.app.launch.linux.SteamEmulatorEnvFacts
import com.skynetemu.app.launch.linux.SteamGameFilesPlanner
import com.skynetemu.app.launch.linux.SteamClientPlanner
import com.skynetemu.app.launch.linux.SteamLaunchOptionsFacts
import com.skynetemu.core.api.LaunchPlan
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import java.io.File
import java.io.IOException

/**
 * The edge of the Steam files of inventory variant L8: reads the facts (the container's FEX configuration), asks [SteamGameFilesPlanner]
 * for the plan (pure), lets `PlanExecutor` write the files in order, and words a failure as the old code did
 * (`IllegalStateException("Cannot prepare Steam ... for <appId>")`, without a cause).
 */
object LinuxSteamFiles {
    /** `~/.skynet/steam-emulator/<appId>.launch`: the launch options of a Steam game's shortcut, for the registered compatibility tool. */
    @JvmStatic
    fun writeLaunchOptions(container: Container, appId: String, options: LinuxLaunchOptions) {
        val plan = SteamGameFilesPlanner.launchOptions(
            SteamLaunchOptionsFacts(appId, container.linuxHomeDir.path, options.env, options.wrapper, options.args),
        )
        apply(plan, appId)
    }

    /**
     * `~/.skynet/steam-emulator/<appId>.env` (and the FEX files next to it) for the Steam game named in [guestCommand]
     * (the word after the client's marker); nothing when it names no game.
     */
    @JvmStatic
    fun writeEmulatorEnvironment(home: File, guestCommand: Array<String>, guestEnv: List<String>, isolateGameGpu: Boolean) {
        var appId: String? = null
        for (i in 0 until guestCommand.size - 1) if (SteamClientPlanner.MARKER == guestCommand[i]) appId = guestCommand[i + 1]
        if (appId == null || !appId.matches(Regex("\\d+"))) return
        val fexConfig = File(home, ".config/fex-emu/Config.json")
        val facts = SteamEmulatorEnvFacts(
            appId = appId, home = home.path, guestEnv = guestEnv, isolateGameGpu = isolateGameGpu,
            fexConfig = if (fexConfig.isFile) FileUtils.readString(fexConfig) else null,
            thunks32Exists = File(home, ".config/fex-emu/ThunkConfig32.json").isFile,
        )
        apply(SteamGameFilesPlanner.emulatorEnvironment(facts), appId)
    }

    private fun apply(plan: LaunchPlan, appId: String) {
        for (planned in plan.effects) {
            try {
                PlanExecutor.apply(planned.effect)
            } catch (e: IOException) {
                val message = SteamGameFilesPlanner.failureText(planned.writer.plugin.value, appId) ?: throw e
                throw IllegalStateException(message)
            }
        }
    }
}
