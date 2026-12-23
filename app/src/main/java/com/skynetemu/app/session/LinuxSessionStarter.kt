package com.skynetemu.app.session

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.earth.EarthLaunch
import com.skynetemu.app.launch.linux.BeamMpLaunch
import com.skynetemu.app.launch.linux.SidecarStartException
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.lsfg.LsfgManager
import com.winlator.cmod.xserver.WindowManager
import com.winlator.cmod.xserver.extensions.DRI3Extension
import com.winlator.cmod.xserver.extensions.MITSHMExtension
import com.winlator.cmod.xserver.extensions.RandrExtension
import com.winlator.cmod.xserver.extensions.XFixesExtension
import com.winlator.cmod.xserver.extensions.XInput2Extension
import com.winlator.cmod.xserver.extensions.XTestExtension
import com.winlator.cmod.xserver.extensions.XkbExtension
import com.winlator.cmod.linux.LinuxDesktop
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.linux.LinuxLiftedBionicSession
import com.winlator.cmod.linux.LinuxLiftedUiOverlay
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.LinuxSteamGames
import com.skynetemu.app.platform.SteamRuntimeCheck
import com.skynetemu.app.platform.SteamShortcutService
import com.winlator.cmod.linux.SteamConsoleBridge
import com.winlator.cmod.linux.SteamDownloadJob
import com.winlator.cmod.linux.SteamGameLaunchMonitor
import com.winlator.cmod.linux.SteamPaths
import com.winlator.cmod.linux.SteamVersionDownloader
import com.winlator.cmod.perf.PerformanceSession
import com.winlator.cmod.telemetry.ErrorReporter
import com.winlator.cmod.telemetry.LinuxDiagnostics
import com.winlator.cmod.telemetry.Telemetry
import com.winlator.cmod.ui.library.GameVersionDownloadDialog
import com.winlator.cmod.ui.library.SteamDownloadOverlay
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.xconnector.UnixSocketConfig
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.xenvironment.XEnvironment
import com.winlator.cmod.xenvironment.components.LinuxProgramLauncherComponent
import com.winlator.cmod.xenvironment.components.PulseAudioComponent
import com.winlator.cmod.xenvironment.components.SysVSharedMemoryComponent
import com.winlator.cmod.xserver.XClientRequestHandler
import com.winlator.cmod.xserver.XServer
import java.io.File

/** What [LinuxSessionStarter] reads from the session and writes back to it. Every getter reads the activity's current value. */
interface LinuxSessionStarterHost {
    val activity: AppCompatActivity
    val handler: Handler?
    val imageFs: ImageFs?
    val container: Container?
    val shortcut: Shortcut?
    val xServer: XServer?
    var desktopSession: Boolean
    val steamClientSession: Boolean
    var linuxRuntime: LinuxRuntime.Installed?
    val gameProfile: GameProfiles.Effective?
    val linuxSession: Boolean
    val exiting: Boolean
    val performanceSession: PerformanceSession?
    val inputControlsView: InputControlsView?
    val preloaderDialog: PreloaderDialog?

    var environment: XEnvironment?
    var steamGameLaunchMonitor: SteamGameLaunchMonitor?
    var steamConsoleBridge: SteamConsoleBridge?
    var liftedUi: android.webkit.WebView?

    fun selectedRendererDriverId(): String?
    fun isLinuxNativeOutput(): Boolean
    fun showDefaultVirtualGamepad()
    fun restoreStoredShowControls()
    fun showProgramExitDialog(message: String)
    fun exit()
    /** Ends the session and starts [intent] again in a fresh process. */
    fun relaunch(intent: android.content.Intent)
}

/**
 * The Linux part of a session start: the environment the startup worker builds (X server connector, audio, proot program),
 * the Steam helpers, the program-exit failure path and the version download. The activity calls it at the same points as
 * the code it replaced; nothing here is read at wire time.
 */
class LinuxSessionStarter(private val host: LinuxSessionStarterHost) {
    private var versionDownloader: SteamVersionDownloader? = null
    private var downloadOverlay: SteamDownloadOverlay? = null
    private var downloadTitle: String = ""

    /** Runs on the startup worker thread (called by the platform launcher through the activity). */
    fun start() {
        stage("environment_setup")
        setupEnvironment()
    }

    private fun setupEnvironment() {
        val activity = host.activity
        val rootPath = host.imageFs!!.rootDir.path
        FileUtils.clear(host.imageFs!!.tmpDir)

        // A file named .xtrace in the container's home turns on logging of every X request (logcat tag XTrace).
        XClientRequestHandler.trace = File(host.container!!.linuxHomeDir, ".xtrace").exists()
        // A file named .xstats turns on a summary every few seconds of what the X server is asked to do and how long it takes (tag XStats).
        XClientRequestHandler.stats = File(host.container!!.linuxHomeDir, ".xstats").exists()
        XClientRequestHandler.keyTrace = File(host.container!!.linuxHomeDir, ".xkeys").exists()
        // Shortcut (else container) extra graphicsFramePacing=1: Present requests are shown on an even grid (see PresentExtension.smoothDue).
        com.winlator.cmod.xserver.extensions.PresentExtension.smoothing =
            "1" == (host.shortcut?.getExtra("graphicsFramePacing")?.takeIf { it.isNotEmpty() } ?: host.container!!.getExtra("graphicsFramePacing"))
        // A file named .xdump logs the stack of every thread 15 seconds in (logcat tag XDump): for finding what a hung X client waits on.
        if (File(host.container!!.linuxHomeDir, ".xdump").exists()) {
            val dumper = Thread(Runnable {
                try { Thread.sleep(15000) } catch (e: InterruptedException) { return@Runnable }
                for (entry in Thread.getAllStackTraces().entries) {
                    val text = StringBuilder("== " + entry.key.name + " " + entry.key.state)
                    for (frame in entry.value) text.append("\n    ").append(frame)
                    Log.w("XDump", text.toString())
                }
            }, "xdump")
            dumper.isDaemon = true
            dumper.start()
        }

        val environment = XEnvironment(activity, host.imageFs)
        host.environment = environment
        environment.addComponent(
            SysVSharedMemoryComponent(
                host.xServer!!,
                UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)))
        environment.addComponent(
            DisplayServers.forSession(host.linuxSession).createConnector(
                host.xServer!!,
                UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)))
        environment.addComponent(
            PulseAudioComponent(
                UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.PULSE_SERVER_PATH), false))

        // The x86 emulator of the program: the container's, or the one its shortcut sets (the desktop has none: it is the container's).
        var linuxContainer: Container? =
            if (host.desktopSession) host.container else LinuxEmulatorSetup.of(host.container, host.shortcut)
        if (host.desktopSession) LinuxDesktop.prepareLaunchers(activity, host.container)
        val command: Array<String> =
            if (host.desktopSession) LinuxDesktop.command(activity, LinuxDesktop.scaleFor(host.xServer!!.screenInfo.width.toInt()))
            else LinuxSession.programCommand(activity, linuxContainer, host.shortcut,
                // A version download: the same client, the desktop one, with the download's own screen over it.
                host.steamClientSession && activity.intent.getStringExtra(GameVersionDownloadDialog.EXTRA_JOB) != null)
        val alternateUi = GameAdapters.usesAlternateRuntime(command)
        if (alternateUi) linuxContainer = GameAdapters.alternateRuntime(command, linuxContainer!!)
        val launcher = LinuxProgramLauncherComponent(linuxContainer, host.linuxRuntime, command)
        val monitor = SteamGameLaunchMonitor(host.container!!.linuxHomeDir) { appId, code, probe ->
            if (!host.exiting && !activity.isFinishing && !activity.isDestroyed) {
                if (probe.isNotEmpty())
                    Telemetry.event("skynet.error", "linux_steam_game_exit", "failure",
                        "skynet.error.stage", "linux_steam_game_exit",
                        "error.type", "exit_$code",
                        "error.message", probe,
                        "skynet.linux.setup", launcher.setupDescription())
                // The launcher's own explanation (its "SkyNetEmu: ..." line before the exit line), not only a line in the log.
                val reason = SteamRuntimeCheck.launcherMessage(appId)
                androidx.appcompat.app.AlertDialog.Builder(activity)
                    .setTitle(R.string.steam_game_launch_failed_title)
                    .setMessage(activity.getString(R.string.steam_game_launch_failed, appId, code)
                        + (if (reason == null) "" else "\n\n$reason")
                        + (if (probe.isEmpty()) "" else "\n\n$probe"))
                    .setPositiveButton(android.R.string.ok, null).show()
            }
        }
        host.steamGameLaunchMonitor = monitor
        monitor.start()
        if (host.steamClientSession) {
            val bridge = SteamConsoleBridge(host.xServer, host.container!!.linuxHomeDir)
            host.steamConsoleBridge = bridge
            bridge.start()
            val jobKey = activity.intent.getStringExtra(GameVersionDownloadDialog.EXTRA_JOB)
            if (jobKey != null) startVersionDownload(jobKey)
        }
        // The output reader runs on its own thread: a moment is left for the last lines (which say how the
        // program ended) to arrive before the result is read from them.
        launcher.setTerminationCallback { status ->
            activity.runOnUiThread {
                host.handler!!.postDelayed({ onProgramExit(launcher, status) }, 500)
            }
        }
        // BeamNG's browser sometimes cannot reach FEXServer at start (a known flake): the game then waits on a dialog nobody can see.
        launcher.setBrowserFailureCallback { activity.runOnUiThread { onBrowserStartFailed() } }
        // BeamMP (a shortcut with the switch on): the launcher starts first, so it listens before the game's mod looks for it, and a launcher that
        // cannot start ends the launch before the game does. Nothing is added for a shortcut without the switch.
        if (!host.desktopSession && !host.steamClientSession && host.shortcut != null) {
            when (val beamMp = BeamMpLaunch.prepare(activity, host.imageFs!!, linuxContainer!!, host.shortcut, command)) {
                BeamMpLaunch.Outcome.Off -> {}
                is BeamMpLaunch.Outcome.Skipped -> {
                    Log.w("BeamMp", "BeamMP is on but not started: " + beamMp.reason)
                    activity.runOnUiThread {
                        android.widget.Toast.makeText(activity, "BeamMP not started: " + beamMp.reason, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                is BeamMpLaunch.Outcome.Failed -> {
                    beamMpFailed(beamMp.message)
                    return
                }
                is BeamMpLaunch.Outcome.Run -> environment.addComponent(beamMp.component)
            }
        }
        // BeamNG.Earth (a shortcut with the switch on): its world server starts first and must listen before the game's level asks for it; a server
        // that cannot start ends the launch before the game does. Nothing is added for a shortcut without the switch.
        if (!host.desktopSession && !host.steamClientSession && host.shortcut != null) {
            when (val earth = EarthLaunch.prepare(activity, host.imageFs!!, linuxContainer!!, host.linuxRuntime, host.shortcut, command)) {
                EarthLaunch.Outcome.Off -> {}
                is EarthLaunch.Outcome.Skipped -> {
                    Log.w("BeamNGEarth", "BeamNG.Earth is on but not started: " + earth.reason)
                    activity.runOnUiThread {
                        android.widget.Toast.makeText(activity, "BeamNG.Earth not started: " + earth.reason, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                is EarthLaunch.Outcome.Failed -> {
                    sidecarFailed(EarthLaunch.LABELS.failureTitle, EarthLaunch.LABELS.failureLead, earth.message)
                    return
                }
                is EarthLaunch.Outcome.Run -> environment.addComponent(earth.component)
            }
        }
        environment.addComponent(launcher)

        val rendererDriver = host.selectedRendererDriverId()
        LinuxDiagnostics.start(activity, File(host.container!!.linuxHomeDir, ".local/share/Steam/logs"),
            { launcher.diagnosticOutput() },
            {
                launcher.setupDescription() +
                    " rendererRequested=" + rendererDriver +
                    " rendererPresent=" + (if (host.shortcut != null) host.shortcut!!.rendererPresentMode else host.container!!.rendererPresentMode) +
                    " resolution=" + host.xServer!!.screenInfo.width + "x" + host.xServer!!.screenInfo.height
            },
            { launcher.processSnapshot() }, { launcher.crashEvidence() })
        try {
            environment.startEnvironmentComponents()
        } catch (e: SidecarStartException) {
            // The environment has been stopped by now; the game was never started.
            sidecarFailed(e.title, e.lead, e.message ?: "The program did not start.")
            return
        }
        host.performanceSession?.setGuestRoot(launcher.pid)
        if (!host.desktopSession && !alternateUi && LinuxLiftedBionicSession.enabled(linuxContainer)) {   // a translated game's UI: its own page, served by the engine
            activity.runOnUiThread {   // this method runs on a worker thread; a WebView belongs to the main one
                val uiRoot = activity.findViewById<FrameLayout>(R.id.FLXServerDisplay)
                if (uiRoot != null && host.liftedUi == null && !activity.isFinishing)
                    host.liftedUi = LinuxLiftedUiOverlay.attach(activity, uiRoot, host.inputControlsView)
                if (host.inputControlsView != null) host.inputControlsView!!.setUiTouchTarget(host.liftedUi)   // the controls are above the page and took every touch: they hand it the ones that hit no control while a menu is shown
                // the game takes a pad: the on-screen one is its controller (after the startup code that applies the saved profile choice)
                Handler(Looper.getMainLooper()).postDelayed({
                    if (activity.isFinishing) return@postDelayed
                    if (host.inputControlsView != null && host.inputControlsView!!.profile == null) { host.showDefaultVirtualGamepad(); host.restoreStoredShowControls() }   // the per-game choice wins over the show-by-default
                    if (host.liftedUi != null) host.liftedUi!!.requestFocus()   // showing the controls took the focus; the page needs it for the pad's "ok"
                }, 3000)
            }
        }
    }

    /**
     * The game's embedded browser failed to start (`CefInitialize failed`: its helper processes could not reach FEXServer). The game does not recover
     * and shows its error in a window the X server cannot draw, so the screen stays black. The session is restarted at once, up to [MAX_BROWSER_RETRIES]
     * times (the failure is random and a restart almost always works); after that one dialog offers a restart or the library.
     */
    private fun onBrowserStartFailed() {
        val activity = host.activity
        if (host.exiting || activity.isFinishing || activity.isDestroyed) return
        val retries = activity.intent.getIntExtra(EXTRA_BROWSER_RETRIES, 0)
        Log.w("LinuxSession", "The game's browser failed to start (CefInitialize failed), earlier automatic restarts: $retries")
        val again = android.content.Intent(activity.intent).putExtra(EXTRA_BROWSER_RETRIES, retries + 1)
        if (retries < MAX_BROWSER_RETRIES) {
            android.widget.Toast.makeText(activity,
                "The game's browser did not start (a known start-up problem). Restarting the game (" + (retries + 1) + " of " + MAX_BROWSER_RETRIES + ")...",
                android.widget.Toast.LENGTH_LONG).show()
            host.relaunch(again)
            return
        }
        host.preloaderDialog?.closeOnUiThread()
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle("The game did not start")
            .setMessage("The game's browser could not start, also after $MAX_BROWSER_RETRIES automatic restarts. This is a random start-up problem; " +
                "starting the game again usually works.")
            .setPositiveButton("Start again") { _, _ -> host.relaunch(android.content.Intent(activity.intent).putExtra(EXTRA_BROWSER_RETRIES, 0)) }
            .setNegativeButton("Close") { _, _ -> host.exit() }
            .setOnCancelListener { host.exit() }
            .show()
    }

    /** The BeamMP launcher could not be started: the game does not start, one dialog says why, and closing it closes the session. */
    private fun beamMpFailed(message: String) =
        sidecarFailed("BeamMP did not start", "The game was not started because the BeamMP launcher could not be started.", message)

    /** A sidecar program (BeamMP's launcher, BeamNG.Earth's server) could not be started: one dialog says why, and closing it closes the session. */
    private fun sidecarFailed(title: String, lead: String, message: String) {
        val activity = host.activity
        Log.e("BeamMp", "$title: $message")
        host.preloaderDialog?.closeOnUiThread()
        activity.runOnUiThread {
            if (host.exiting || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage("$lead\n\n$message")
                .setPositiveButton(android.R.string.ok) { _, _ -> host.exit() }
                .setOnCancelListener { host.exit() }
                .show()
        }
    }

    /** A Linux program ended: a failure is explained to the user before the session is closed. */
    private fun onProgramExit(launcher: LinuxProgramLauncherComponent, prootStatus: Int) {
        val activity = host.activity
        val status = launcher.guestStatus(prootStatus)
        val downloader = versionDownloader
        if (downloader != null && !downloader.over() && !host.exiting) {
            // The Steam client the download runs in has gone: the download fails (it can be resumed) and its screen says so.
            downloader.sessionEnded(ProgramExitDialog.steamEndedDuringDownloadMessage(status))
            return
        }
        if (status == 0 || host.exiting || activity.isFinishing || activity.isDestroyed) {
            host.exit()
            return
        }
        host.preloaderDialog!!.closeOnUiThread()
        ErrorReporter.linuxExit(status, launcher.secondsRunning(), launcher.setupDescription(), launcher.lastOutput(40))
        // Exit reporting captured this session's suppliers; a dead launcher must not trigger later stall warnings.
        LinuxDiagnostics.stop()
        host.showProgramExitDialog(ProgramExitDialog.linuxExitMessage(
            status, launcher.secondsRunning(), launcher.venusProbe(), launcher.lastOutput(12)))
    }

    /** The version download of a job: the downloader types into this session's Steam console, the overlay shows how far it is. */
    private fun startVersionDownload(jobKey: String) {
        val activity = host.activity
        val paths = SteamPaths(host.container!!.linuxHomeDir)
        val job = SteamDownloadJob.load(paths.jobsDir(), jobKey)
        if (job == null) {
            android.widget.Toast.makeText(activity, "The download job is missing.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        downloadTitle = job.gameName + " " + job.versionLabel
        val overlay = SteamDownloadOverlay(activity, downloadTitle,
            { versionDownloader?.cancel() }, { host.exit() })
        downloadOverlay = overlay
        // "steam_download_no_overlay" (debugging): the client's own window stays visible to watch its console.
        if (!activity.intent.getBooleanExtra("steam_download_no_overlay", false)) activity.runOnUiThread { overlay.show() }
        val downloader = SteamVersionDownloader(job, host.container!!.linuxHomeDir,
            { finished, folder -> com.winlator.cmod.linux.GameVersionShortcut.create(activity, finished, folder) { } },
            { status ->
                downloadOverlay!!.update(status)
                com.winlator.cmod.linux.DownloadNotification.update(activity, downloadTitle, status)
                if (status.state == SteamDownloadJob.State.CANCELLED) host.exit()
            })
        versionDownloader = downloader
        downloader.start()
    }

    /**
     * The onCreate step that finds the Linux runtime. Returns false when onCreate must return (the activity is finishing or
     * restarting); true to go on. Sets the runtime and the desktop flag on the activity at the same moments as before.
     */
    fun resolveRuntime(shortcutPath: String?): Boolean {
        val activity = host.activity
        host.linuxRuntime = LinuxRuntime.resolve(activity, LinuxEmulatorSetup.of(host.container, host.shortcut))
        if (host.linuxRuntime == null) {
            android.widget.Toast.makeText(activity, "This container's Linux runtime is not installed. Download it in Components.",
                android.widget.Toast.LENGTH_LONG).show()
            activity.finish()
            return false
        }
        if (!runtimesPresent()) return false
        if (shortcutPath == null || shortcutPath.isEmpty()) {
            // No program asked for: the container's desktop, when it is switched on and installed.
            if (!LinuxDesktop.enabled(host.container)) {
                android.widget.Toast.makeText(activity, "Choose a program to start in this container.", android.widget.Toast.LENGTH_LONG).show()
                activity.finish()
                return false
            }
            if (!LinuxDesktop.isInstalled(activity, host.linuxRuntime)) {
                // Offered once, then the screen starts again with the desktop in place.
                LinuxDesktop.offerInstall(activity, { activity.recreate() }, { activity.finish() })
                return false
            }
            host.desktopSession = true
        }
        return true
    }

    /**
     * A Steam game that needs a Steam Linux Runtime which is not installed (or stuck half installed) does not start: one dialog names
     * what is missing. Returns false when it was shown (the session closes when the dialog does). Reads files only; never touches
     * Steam's online or offline state.
     */
    private fun runtimesPresent(): Boolean {
        val activity = host.activity
        val container = host.container
        val shortcut = host.shortcut
        if (container == null || shortcut == null || host.desktopSession || !LinuxSession.isSteamGame(shortcut.path)) return true
        val appId = LinuxSession.steamAppId(shortcut.path)
        if (!appId.matches(Regex("\\d+"))) return true
        if (GameProfiles.resolve(activity, container, shortcut)?.runsWithoutSteam() == true) return true
        val game = LinuxSteamGames.game(container, appId) ?: return true
        val problems = SteamRuntimeCheck.problems(container, game)
        if (problems.isEmpty()) return true
        val list = problems.joinToString("\n") {
            activity.getString(
                if (it.unfinished) R.string.steam_runtime_item_unfinished else R.string.steam_runtime_item_missing,
                it.runtime.label, it.runtime.appId)
        }
        val client = ContainerManager.linuxShortcutFile(container, SteamShortcutService.CLIENT_SHORTCUT)
        val builder = androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(R.string.steam_runtime_missing_title)
            .setMessage(activity.getString(R.string.steam_runtime_missing, game.name, list))
            .setPositiveButton(android.R.string.ok) { _, _ -> activity.finish() }
            .setOnCancelListener { activity.finish() }
        if (client.isFile) {
            builder.setNeutralButton(R.string.steam_runtime_open_steam) { _, _ ->
                // The Steam client's own session; the user decides there whether Steam goes online.
                activity.startActivity(android.content.Intent().setClassName(activity.packageName, "com.winlator.cmod.XServerDisplayActivity")
                    .putExtra("container_id", container.id)
                    .putExtra("shortcut_path", client.path))
                activity.finish()
            }
        }
        builder.show()
        return false
    }

    /** A Linux shortcut's own frame generation settings win over its container's for this session. */
    fun beginFrameGenerationSession() {
        val shortcut = host.shortcut
        val gameProfile = host.gameProfile
        val shortcutMultiplier = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_MULTIPLIER)
        val shortcutFlow = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_FLOW_SCALE)
        val shortcutLayer = shortcut!!.getExtra(LsfgManager.EXTRA_LAYER)
        val shortcutPresent = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_PRESENT_MODE)
        val shortcutPerformance = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_PERFORMANCE_MODE)
        val shortcutEngine = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_ENGINE)
        val layer: Boolean? = if (shortcutLayer.isEmpty()) null else "0" != shortcutLayer
        var multiplier: Int? = null
        var flow: Float? = null
        val performance: Boolean? =
            if (shortcutPerformance.isEmpty()) null else "1" == shortcutPerformance || "true".equals(shortcutPerformance, ignoreCase = true)
        try { if (shortcutMultiplier.isNotEmpty()) multiplier = Integer.valueOf(shortcutMultiplier) } catch (ignored: NumberFormatException) {}
        try { if (shortcutFlow.isNotEmpty()) flow = java.lang.Float.valueOf(shortcutFlow) } catch (ignored: NumberFormatException) {}
        // An old shortcut has no engine value and follows its container (absent there means "lsfg": unchanged behaviour).
        LsfgManager.beginSession(multiplier, flow, layer, if (shortcutPresent.isEmpty()) null else shortcutPresent, performance,
            if (shortcutEngine.isEmpty()) null else shortcutEngine)
    }

    /**
     * A Linux program can list the container's resolution and the standard ones below it and pick one (RandR): the
     * screen takes its size, and the picture is scaled to the display as before.
     */
    fun configureRandr() {
        val randr = host.xServer!!.getExtension<RandrExtension>(RandrExtension.MAJOR_OPCODE.toInt())
        // (A file Winlator/no-randr-modes on shared storage turns the modes off: for finding out what a RandR 1.3 breaks.)
        randr.setModesEnabled(!File(android.os.Environment.getExternalStorageDirectory(), "Winlator/no-randr-modes").exists())
    }

    /** The extensions a Linux session's X server has: the glibc clients cannot use some of the Wine ones. */
    fun configureExtensions() {
        val xServer = host.xServer!!
        // glibc clients cannot use these: MIT-SHM needs the app's bionic SysV shim, and DRI3 only takes the
        // Wine wrapper's AHardwareBuffer sockets. Without them clients send images over the socket. Present stays:
        // Mesa sends Present requests unconditionally and libxcb drops the connection if the server lacks it.
        xServer.extensions.put(XkbExtension.MAJOR_OPCODE.toInt(), XkbExtension())
        xServer.extensions.put(XFixesExtension.MAJOR_OPCODE.toInt(), XFixesExtension())
        xServer.extensions.put(XInput2Extension.MAJOR_OPCODE.toInt(), XInput2Extension(xServer))
        // An on-screen keyboard of the desktop types through XTEST.
        xServer.extensions.put(XTestExtension.MAJOR_OPCODE.toInt(), XTestExtension(xServer))
        // Like a real X server, start with the focus on PointerRoot, not None.
        xServer.windowManager.setFocus(xServer.windowManager.rootWindow, WindowManager.FocusRevertTo.POINTER_ROOT)
        xServer.extensions.remove(MITSHMExtension.MAJOR_OPCODE.toInt())
        // Only "native" output talks DRI3 (a client hands over dma-bufs); the default draws on the CPU, which Mesa
        // picks by itself when the extension is missing.
        if (!host.isLinuxNativeOutput()) {
            xServer.extensions.remove(DRI3Extension.MAJOR_OPCODE.toInt())
        }
    }

    companion object {
        /** The session intent's count of automatic restarts after a browser start failure. */
        private const val EXTRA_BROWSER_RETRIES = "skynet.browserRetries"
        private const val MAX_BROWSER_RETRIES = 2

        /** One line of the "LinuxStartup" log: the stage reached and the boot time. */
        @JvmStatic
        fun stage(name: String) {
            Log.i("LinuxStartup", "stage=" + name + " boot_ms=" + SystemClock.elapsedRealtime())
        }
    }
}
