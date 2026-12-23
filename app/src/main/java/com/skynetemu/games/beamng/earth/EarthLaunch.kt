package com.skynetemu.games.beamng.earth

import android.content.Context
import android.util.Log
import com.skynetemu.app.games.CompanionOutcome
import com.skynetemu.app.games.GameLaunchFacts
import com.skynetemu.app.launch.linux.GameLaunchCommand
import com.skynetemu.app.launch.sidecar.SidecarComponent
import com.skynetemu.app.launch.sidecar.SidecarLabels
import com.skynetemu.app.launch.sidecar.SidecarPlan
import com.skynetemu.app.launch.sidecar.SidecarStartException
import com.skynetemu.core.api.features.Support
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.beamng.BeamNgSupport
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxFexBionicSession
import com.winlator.cmod.linux.LinuxRootfs
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/**
 * The edge of a BeamNG.Earth launch: decides whether a session starts the world server, reads the facts the plan needs (the game's folder and user
 * folder, the installed server, the root filesystem, Android's DNS), builds the server's launch through the app's own FEX planner (the same code
 * that starts the game, so the server gets the same environment, FEX configuration and shims) and hands back the sidecar component that runs it.
 * The game-feature host calls it only for a shortcut whose switch is on.
 */
object EarthLaunch {
    private const val TAG = "BeamNGEarth"

    /** What the sidecar's messages say about the server. It listens about 30 s after a start on a fast device; a cold start is slower. */
    val LABELS = SidecarLabels(
        name = "BeamNG.Earth server",
        tag = TAG,
        startTimeoutMs = 240_000L,
        noListenHint = "It needs the network (it reads the map's index first) and the device may be busy; its own messages are in the log below. " +
            "If this keeps happening, turn BeamNG.Earth off for this shortcut in Game settings.",
        portBusyHint = "Another BeamNG.Earth server may still be running (close it, or the game that started it) or another app listens on that port.",
        missingFileMessage = "The BeamNG.Earth server is running, but %s is missing.",
        failureTitle = "BeamNG.Earth did not start",
        failureLead = "The game was not started because the BeamNG.Earth server could not be started.",
    )

    /**
     * A Linux session: the world server is started through the app's own FEX planner (the same code that starts the game, so it gets the same
     * environment, FEX configuration and shims) in the session's container. The host has read the program and its arguments from the session's command.
     */
    @JvmStatic
    fun prepareLinux(facts: GameLaunchFacts): CompanionOutcome {
        val context = facts.context
        val container = facts.container
        val runtime = facts.linuxRuntime ?: return CompanionOutcome.Skipped("The Linux runtime is not installed.")
        val game = BeamNgAdapter.linuxStreamedWorldSupport(context, facts.program)
        val rootfs = LinuxRootfs.resolve(context, container)
        val installed = EarthServerStore.installed(context)
        val (ram, free) = EarthRules.deviceBytes(context)
        val support = EarthRules.support(
            EarthRules.Facts(
                game = game, emulatorChoice = LinuxEmulator.choice(container), directRoute = EarthRules.directRoute(container),
                rootfsInstalled = rootfs != null, ramBytes = ram, freeBytes = free,
                cacheGb = EarthRules.cacheGb(facts.shortcut), componentInstalled = installed != null,
            )
        )
        if (support is Support.Unsupported) return CompanionOutcome.Skipped(support.reason)
        val available = game as? BeamNgSupport.Available ?: return CompanionOutcome.Skipped("BeamNG.Earth is not available for this game.")
        if (installed == null)
            return CompanionOutcome.Failed("The BeamNG.Earth server is not downloaded. Open this shortcut's Game settings and turn BeamNG.Earth on to download it.")
        if (rootfs == null) return CompanionOutcome.Failed("FEX's x86-64 root filesystem is not installed (Components, Linux Root filesystem).")

        val userPath = GameLaunchCommand.userPath(
            facts.program, facts.arguments, container.linuxHomeDir, File(container.linuxHomeDir, ".local/share/BeamNG/BeamNG.drive"),
        )
        return guarded {
            start(context, facts.imageFs, container, runtime, installed, rootfs, available.gameRoot, File(userPath, "current"), EarthRules.cacheGb(facts.shortcut))
        }
    }

    /**
     * The Windows counterpart, for a session that runs BeamNG in Wine. The world server is the same Linux program, started through the app's FEX
     * planner with the Linux side of the app ([EarthRules.serverHost]) while the game runs in Wine; only the game and its user folder are found
     * differently. The facts' arguments are the game's final arguments (the profile's `-userpath` included).
     */
    @JvmStatic
    fun prepareWindows(facts: GameLaunchFacts): CompanionOutcome {
        val context = facts.context
        val available = when (val game = BeamNgAdapter.windowsStreamedWorldSupport(context, facts.program)) {
            is BeamNgSupport.Available -> game
            is BeamNgSupport.Unavailable -> return CompanionOutcome.Skipped(game.reason)
            BeamNgSupport.NotOffered -> return CompanionOutcome.Skipped("This program is not a game BeamNG.Earth supports.")
        }
        val userPath = EarthRules.windowsUserPath(facts.imageFs, facts.container, facts.arguments)
            ?: return CompanionOutcome.Skipped("The game's user folder is not known (the game profile sets it with -userpath).")
        val host = when (val found = EarthRules.serverHost(context)) {
            is EarthRules.HostResult.Missing -> return CompanionOutcome.Skipped(found.reason)
            is EarthRules.HostResult.Found -> found.host
        }
        val installed = EarthServerStore.installed(context)
        val (ram, free) = EarthRules.deviceBytes(context)
        val support = EarthRules.support(
            EarthRules.Facts(
                game = available, emulatorChoice = LinuxEmulator.FEX, directRoute = true, rootfsInstalled = true,
                ramBytes = ram, freeBytes = free, cacheGb = EarthRules.cacheGb(facts.shortcut), componentInstalled = installed != null,
            )
        )
        if (support is Support.Unsupported) return CompanionOutcome.Skipped(support.reason)
        if (installed == null)
            return CompanionOutcome.Failed("The BeamNG.Earth server is not downloaded. Open this shortcut's Game settings and turn BeamNG.Earth on to download it.")
        return guarded {
            start(context, facts.imageFs, host.container, host.runtime, installed, host.rootfs, available.gameRoot, File(userPath, "current"), EarthRules.cacheGb(facts.shortcut))
        }
    }

    private fun guarded(block: () -> CompanionOutcome): CompanionOutcome = try {
        block()
    } catch (e: IOException) {
        CompanionOutcome.Failed("The BeamNG.Earth server could not be prepared: " + e.message)
    } catch (e: RuntimeException) {
        Log.e(TAG, "cannot prepare the server's launch", e)
        CompanionOutcome.Failed("The BeamNG.Earth server could not be prepared: " + (e.cause?.message ?: e.message))
    }

    @Throws(IOException::class)
    private fun start(
        context: Context, imageFs: ImageFs, container: Container, runtime: LinuxRuntime.Installed,
        installed: EarthServerStore.Installed, rootfs: LinuxRootfs.Installed, gameRoot: File, userDir: File, cacheGb: Int,
    ): CompanionOutcome {
        val cache = EarthServerStore.cacheDir(context).also { it.mkdirs() }
        val semaphores = EarthServerStore.semaphoreDir(context).also { dir -> dir.deleteRecursively(); dir.mkdirs() }
        EarthDns.write(rootfs.dir, EarthDns.servers(context))

        // The server is a program of the session like any other: the same direct command, planned by the same FEX code that plans the game. Its own
        // FEX configuration file (so the game's is not rewritten), the semaphore library, and no telemetry, ever.
        val options = listOf(
            "BNE_TELEMETRY=off",
            "SKY_SEM_DIR=" + quote(semaphores.path),
            "SKY_FEX_CONFIG_NAME=earth",
            "SKY_FEX_EXTRA_SHIMS=libskysem_x64.so",
            "PYTHONUNBUFFERED=1",
            "--no-game", "--no-beammp", "--no-update-check", "--no-terminal",
            "--user-dir", quote(userDir.path),
            "--game-dir", quote(gameRoot.path),
            "--cache-dir", quote(cache.path),
            "--", "--cache-cap", cacheGb.toString(),
        ).joinToString(" ")
        val guestCommand = LinuxSession.programCommand(context, container, installed.program.path, options)
        if (guestCommand.firstOrNull() != "/bin/bash")
            return CompanionOutcome.Failed("The BeamNG.Earth server cannot start in this shortcut: " + (guestCommand.lastOrNull() ?: "no reason given"))
        val launch = LinuxSession.build(context, imageFs, container, runtime, guestCommand)
        if (launch.executionMode != "fex_bionic")
            return CompanionOutcome.Failed("BeamNG.Earth needs the shortcut to run through FEX on Android's own C library, without PRoot; this one runs as ${launch.executionMode}.")

        val environment = LinkedHashMap<String, String>()
        for (entry in launch.hostEnv) {
            val at = entry.indexOf('=')
            if (at > 0) environment[entry.substring(0, at)] = entry.substring(at + 1)
        }
        val logs = File(container.linuxHomeDir, ".cache/beamng-earth/logs")
        val plan = SidecarPlan(
            command = launch.argv.toList(),
            environment = environment,
            workingDirectory = (launch.workingDir ?: installed.program.parentFile!!).path,
            directories = listOf(cache.path, logs.path),
            ports = listOf(EarthFeature.PORT),
            labels = LABELS,
        )
        Log.i(TAG, "BeamNG.Earth on: server ${installed.id}, game ${gameRoot.path}, user folder ${userDir.path}, cache $cacheGb GB at ${cache.path}")
        // The FEX server (the part of FEX every x86-64 process connects to) is started first, as the game's own component would: it is the same one.
        val component = SidecarComponent(plan, File(logs, "launcher.log")) { env ->
            val server = try {
                LinuxFexBionicSession.startServer(env, launch) { line -> if (!line.isNullOrEmpty()) Log.i(TAG, "fex: $line") }
            } catch (e: IOException) {
                throw SidecarStartException("FEX's server could not be started: " + e.message, LABELS.failureTitle, LABELS.failureLead)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw SidecarStartException("The start was interrupted.", LABELS.failureTitle, LABELS.failureLead)
            }
            ({ server.requestStop() })
        }
        return CompanionOutcome.Run(component)
    }

    /** A word of the launch options with its spaces kept (the options are split like a shell's, with quotes). */
    private fun quote(path: String): String {
        require('"' !in path && '\\' !in path) { "unsupported character in a path: $path" }
        return if (path.any { it.isWhitespace() }) "\"$path\"" else path
    }
}
