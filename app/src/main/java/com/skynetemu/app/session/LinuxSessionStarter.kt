package com.skynetemu.app.session

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.games.GameAdapters
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.linux.LinuxDesktop
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.linux.LinuxLiftedBionicSession
import com.winlator.cmod.linux.LinuxLiftedUiOverlay
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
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
    val desktopSession: Boolean
    val steamClientSession: Boolean
    val linuxRuntime: LinuxRuntime.Installed?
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
    fun showDefaultVirtualGamepad()
    fun showProgramExitDialog(message: String)
    fun exit()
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
                androidx.appcompat.app.AlertDialog.Builder(activity)
                    .setTitle(R.string.steam_game_launch_failed_title)
                    .setMessage(activity.getString(R.string.steam_game_launch_failed, appId, code)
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
        environment.startEnvironmentComponents()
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
                    if (host.inputControlsView != null && host.inputControlsView!!.profile == null) host.showDefaultVirtualGamepad()
                    if (host.liftedUi != null) host.liftedUi!!.requestFocus()   // showing the controls took the focus; the page needs it for the pad's "ok"
                }, 3000)
            }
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

    companion object {
        /** One line of the "LinuxStartup" log: the stage reached and the boot time. */
        @JvmStatic
        fun stage(name: String) {
            Log.i("LinuxStartup", "stage=" + name + " boot_ms=" + SystemClock.elapsedRealtime())
        }
    }
}
