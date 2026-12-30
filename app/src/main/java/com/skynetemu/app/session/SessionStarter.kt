package com.skynetemu.app.session

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.drawerlayout.widget.DrawerLayout
import androidx.preference.PreferenceManager
import com.skynetemu.app.features.OverlayGamepadInput
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.platform.AppPlatforms
import com.skynetemu.app.platform.SteamLinuxPlatform
import com.winlator.cmod.R
import com.winlator.cmod.XServerDisplayActivity
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.FramePipelineDiagnostics
import com.winlator.cmod.linux.LinuxBionicSession
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.linux.LinuxShortcutDefaults
import com.winlator.cmod.inputcontrols.NativeInputTransport
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.winhandler.WinHandler
import com.winlator.cmod.core.WineRequestHandler
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.contentdialog.DXVKConfigDialog
import com.winlator.cmod.contentdialog.DebugDialog
import com.winlator.cmod.contentdialog.GraphicsDriverConfigDialog
import com.winlator.cmod.core.KeyValueSet
import com.winlator.cmod.core.OnExtractFileListener
import com.winlator.cmod.core.ProcessHelper
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WinlatorLogcatLogger
import com.winlator.cmod.input.TouchInputMode
import com.winlator.cmod.linux.LinuxDesktop
import com.winlator.cmod.linux.LinuxTouchMode
import com.winlator.cmod.lsfg.LsfgManager
import com.winlator.cmod.widget.LogView
import cn.sherlock.com.sun.media.sound.SF2Soundbank
import com.skynetemu.app.display.DisplayServers
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.midi.MidiHandler
import com.winlator.cmod.midi.MidiManager
import com.winlator.cmod.xserver.ScreenInfo
import com.winlator.cmod.xserver.XServer
import android.content.pm.ActivityInfo
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.HashMap
import java.util.Locale
import java.io.IOException

/**
 * What [SessionStarter] reads from the session and writes back to it. Every getter reads the activity's current value at the
 * moment of the call; the setters assign the activity's field at once (the next statement may read it through the activity).
 */
interface SessionStarterHost {
    val activity: XServerDisplayActivity

    var preloaderDialog: PreloaderDialog?
    var preferences: SharedPreferences?
    var cursorLock: Boolean
    var isDarkMode: Boolean
    var handler: Handler?
    var playtimeTracker: PlaytimeTracker?
    var hideControlsRunnable: Runnable?
    var contentsManager: ContentsManager?
    val inputControlsView: InputControlsView?
    var drawerLayout: DrawerLayout?
    val sidebarPanels: SidebarPanels
    var imageFs: ImageFs?
    var winHandler: WinHandler?
    var wineRequestHandler: WineRequestHandler?
    var container: Container?
    var shortcut: Shortcut?
    var linuxSession: Boolean
    var steamClientSession: Boolean
    var steamSession: Boolean
    var desktopSession: Boolean
    var gameProfile: GameProfiles.Effective?
    var wineCpuTopologyValue: String
    var firstTimeBoot: Boolean
    var wineInfo: WineInfo?
    var windowsLaunchPlan: WindowsLaunchPlan?
    var debugDialog: DebugDialog?
    var winlatorLogcatLogger: WinlatorLogcatLogger?
    var graphicsDriver: String
    var graphicsDriverConfig: HashMap<String, String>?
    var audioDriver: String
    var dxwrapper: String
    var dxwrapperConfig: KeyValueSet?
    var lc_all: String
    var vkbasaltConfig: String
    var simulateTouchScreen: Boolean
    var isRelativeMouseMovement: Boolean
    var isMouseDisabled: Boolean
    var touchInputMode: String
    var onExtractFileListener: OnExtractFileListener?
    var inputControlsManager: InputControlsManager?
    var xServer: XServer?
    var performanceMode: Boolean
    var presentRR: Boolean
    var backPressure: Boolean
    var precisePresentation: Boolean
    var textureFilter: Int
    var midiHandler: MidiHandler?
    val exiting: Boolean
    fun isDisplayXEnabled(): Boolean
    fun applyCursorVisibility()
    fun setConfigChangedCallback(callback: Runnable)
}

/**
 * The start-up sequence of the session activity's onCreate, in phases. Moved out of XServerDisplayActivity as it was: the activity
 * calls the phases at the same points, in the same order, on the same thread (UI), and keeps the early returns that call finish().
 */
class SessionStarter(
    private val host: SessionStarterHost,
    private val displayRefresh: DisplayRefresh,
    private val linuxSessionStarter: LinuxSessionStarter,
    private val sidebarMousePresenter: SidebarMousePresenter,
    private val windowEvents: WindowEvents,
    private val sessionNotification: SessionNotification,
    private val rendererChoice: RendererChoice,
    private val uiSetup: UiSetup,
    private val sidebarInputPresenter: SidebarInputPresenter,
) {
    /** The identity of the session the intent asks for. */
    class SessionTarget(val shortcutPath: String?)

    /** What the preferences say about logging. */
    class LogSettings(val enableLogs: Boolean, val enableWinlatorLogs: Boolean)

    private val activity: XServerDisplayActivity get() = host.activity
    private var containerManager: ContainerManager? = null

    /** Preloader, preferences, preferred refresh rate, flags, handler, playtime tracker, controls auto-hide, contents. */
    fun initServices() {
        host.preloaderDialog = PreloaderDialog(activity)
        host.preferences = PreferenceManager.getDefaultSharedPreferences(activity)

        displayRefresh.chooseInitialRate(host.preferences!!)

        host.cursorLock = host.preferences!!.getBoolean("cursor_lock", true)

        host.isDarkMode = host.preferences!!.getBoolean("dark_mode", false)

        val handler = Handler(Looper.getMainLooper())
        host.handler = handler
        val tracker = PlaytimeTracker(handler)
        host.playtimeTracker = tracker
        tracker.start()

        host.hideControlsRunnable = Runnable {
            if (SidebarInputPresenter.DISABLE_TOUCHSCREEN_AUTO_HIDE) {
                return@Runnable
            }

            val controls = host.inputControlsView
            if (host.preferences!!.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)
                && controls != null
                && controls.profile != null
            ) {
                controls.visibility = View.GONE
                Log.d("XServerDisplayActivity", "Touchscreen controls hidden after timeout.")
            }
        }

        host.contentsManager = ContentsManager(activity)
        host.contentsManager!!.syncContents()
    }

    /** The side drawer: locked closed, no insets, the sidebar panels follow it. */
    fun setupDrawer() {
        val drawer = activity.findViewById<DrawerLayout>(R.id.DrawerLayout)
        host.drawerLayout = drawer
        drawer.setOnApplyWindowInsetsListener { _, windowInsets -> windowInsets.replaceSystemWindowInsets(0, 0, 0, 0) }
        drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                host.sidebarPanels.reopenActive()
            }

            override fun onDrawerClosed(drawerView: View) {
                host.sidebarPanels.hideAll()
            }
        })
    }

    fun readLogSettings(): LogSettings {
        val prefs = host.preferences!!
        val enableLogs = prefs.getBoolean("enable_wine_debug", AppUtils.isDebugBuild(activity))
            || prefs.getBoolean("enable_box64_logs", AppUtils.isDebugBuild(activity))
        val enableWinlatorLogs = prefs.getBoolean("enable_winlator_logs", AppUtils.isDebugBuild(activity))
        return LogSettings(enableLogs, enableWinlatorLogs)
    }

    /** The image file system, the fake input devices, the Win handler and the Wine request handler. Returns the fake input directory. */
    fun prepareImageFs(): File {
        host.imageFs = ImageFs.find(activity)

        val devInputDir = File(host.imageFs!!.rootDir, "dev/input")
        if (devInputDir.exists() || devInputDir.mkdirs()) {
            for (i in 0 until 4) {
                val eventFile = File(devInputDir, "event$i")
                if (eventFile.exists()) eventFile.delete()
            }
        }

        host.winHandler = WinHandler(activity)
        host.wineRequestHandler = WineRequestHandler(activity)
        host.winHandler!!.setFakeInputPath(devInputDir.absolutePath)
        return devInputDir
    }

    /**
     * The container and the shortcut path from the intent (or the .desktop file), the playtime statistics' name. Returns null when
     * the container does not exist: the activity then finishes.
     */
    fun resolveContainer(): SessionTarget? {
        containerManager = ContainerManager(activity)
        val intent = activity.intent
        host.container = containerManager!!.getContainerById(intent.getIntExtra("container_id", 0))

        val shortcutPath = intent.getStringExtra("shortcut_path")
        Log.d("XServerDisplayActivity", "Shortcut Path: $shortcutPath")

        var containerId = intent.getIntExtra("container_id", 0)
        Log.d("XServerDisplayActivity", "Container ID from Intent: $containerId")
        if (containerId == 0) {
            Log.d("XServerDisplayActivity", "Container ID is 0, attempting to parse from .desktop file")
        }

        if (containerId == 0 && shortcutPath != null && shortcutPath.isNotEmpty()) {
            val shortcutFile = File(shortcutPath)
            containerId = DesktopFileReader.containerId(shortcutFile)
            Log.d("XServerDisplayActivity", "Parsed Container ID from .desktop file: $containerId")
        }

        val tracker = host.playtimeTracker!!
        tracker.open(activity.getSharedPreferences("playtime_stats", Context.MODE_PRIVATE))
        var shortcutName = intent.getStringExtra("shortcut_name")

        if (shortcutPath != null && shortcutPath.isNotEmpty()) {
            if (shortcutName == null || shortcutName.isEmpty()) {
                shortcutName = DesktopFileReader.shortcutName(File(shortcutPath))
                Log.d("XServerDisplayActivity", "Parsed Shortcut Name from .desktop file: $shortcutName")
            }
        } else {
            Log.d("XServerDisplayActivity", "No shortcut path provided, skipping shortcut parsing.")
        }

        tracker.setShortcutName(shortcutName)
        tracker.incrementPlayCount()

        Log.d("XServerDisplayActivity", "Final Container ID: $containerId")

        host.container = containerManager!!.getContainerById(containerId)

        if (host.container == null) {
            Log.e("XServerDisplayActivity", "Failed to retrieve container with ID: $containerId")
            return null
        }
        return SessionTarget(shortcutPath)
    }

    /** The Linux flag, the shortcut, the Steam flags of a Linux program. */
    fun createSessionState(shortcutPath: String?) {
        val container = host.container!!
        host.linuxSession = container.isLinux
        if (host.linuxSession) LinuxSessionStarter.stage("activity_setup")
        FramePipelineDiagnostics.configure(activity)
        if (shortcutPath != null && shortcutPath.isNotEmpty()) {
            host.shortcut = Shortcut(container, File(shortcutPath))
            if (host.linuxSession) LinuxShortcutDefaults.snapshot(activity, container, host.shortcut)
            // Only the Steam flavor of the Linux platform knows the Steam program addresses.
            val sessionPlatform = AppPlatforms.forProgram(container, host.shortcut!!.path)
            if (sessionPlatform is SteamLinuxPlatform) {
                host.steamClientSession = sessionPlatform.isClient(host.shortcut!!.path)
                host.steamSession = sessionPlatform.owns(host.shortcut!!.path)
            }
        }
    }

    /** Starts the controller transport. Returns false when it could not start (a toast was shown): the activity then finishes. */
    fun startControllerTransport(devInputDir: File): Boolean {
        val shortcut = host.shortcut
        val container = host.container!!
        val legacyController = "legacy" == (if (shortcut != null) shortcut.getExtra("controllerTransport") else container.getExtra("controllerTransport"))
            || (host.linuxSession && LinuxBionicSession.enabled(LinuxEmulatorSetup.of(container, shortcut)))
        try {
            NativeInputTransport.start(devInputDir.absolutePath, legacyController)
        } catch (e: IOException) {
            Log.e("SkyInput", "Controller transport could not start", e)
            Toast.makeText(activity, "Controller transport could not start: " + e.message, Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    /** The container becomes the active one. */
    fun activateContainer() {
        containerManager!!.activateContainer(host.container)
    }
    /** The task affinity masks the session assigns. */
    class CpuAffinity(val mask: Short, val maskWoW64: Short)

    /** What the game's registry profile says (a Linux shortcut only) and the Linux frame generation session. */
    fun beginProfileAndFrameGeneration() {
        val shortcut = host.shortcut
        val container = host.container!!
        // What the game's registry profile says about this shortcut (a Linux one only); the shortcut's own choices win over it.
        host.gameProfile = if (shortcut != null && container.isLinux) GameProfiles.resolve(activity, container, shortcut) else null
        // A shortcut's own frame generation settings win over its container's for this session (a Windows shortcut has them too).
        LsfgManager.endSession()
        if (shortcut != null) {
            linuxSessionStarter.beginFrameGenerationSession()
        }
        // ZeroFG on a Windows session runs in the Vulkan renderer: say so now, before the sidebar is built (the launch arms it).
        if (!container.isLinux) {
            val gles = host.isDisplayXEnabled() || (if (shortcut != null) shortcut.rendererNative else container.isRendererNative)
            LsfgManager.useHostRenderer(LsfgManager.usesHostEngineOnWindows(container, gles))
        }
    }

    /** CPU affinity, the synced CPU topology value, the first-boot flag. Returns the masks; the activity keeps them. */
    fun resolveAffinityAndBoot(): CpuAffinity {
        val shortcut = host.shortcut
        val container = host.container!!
        var taskAffinityMask = ProcessHelper.getAffinityMask(container.getCPUList(true)).toShort()
        var taskAffinityMaskWoW64 = ProcessHelper.getAffinityMask(container.getCPUListWoW64(true)).toShort()

        var affinityCpuList = container.getCPUList(true)

        if (shortcut != null) {
            affinityCpuList = shortcut.getExtra("cpuList", container.getCPUList(true))
            taskAffinityMask = ProcessHelper.getAffinityMask(affinityCpuList).toShort()
            taskAffinityMaskWoW64 = taskAffinityMask
        }

        val syncCpuTopology = if (shortcut != null)
            shortcut.getExtra("syncCpuTopology", if (container.isSyncCpuTopology) "1" else "") == "1"
        else container.isSyncCpuTopology

        host.wineCpuTopologyValue = ""
        if (syncCpuTopology && affinityCpuList != null && affinityCpuList.isNotEmpty()) {
            val coreCount = java.util.regex.Pattern.compile(",").split(affinityCpuList).size
            host.wineCpuTopologyValue = "$coreCount:$affinityCpuList"
        }

        val wmClass = if (shortcut != null) shortcut.getExtra("wmClass", "") else ""
        Log.d("XServerDisplayActivity", "Startup wmClass: $wmClass")

        host.firstTimeBoot = container.getExtra("imgVersion").isEmpty()
        return CpuAffinity(taskAffinityMask, taskAffinityMaskWoW64)
    }

    /** The Wine to run and its launch plan (Windows sessions only). Returns false when the plan is invalid (a toast was shown): the activity then finishes. */
    fun resolveWindowsLaunch(): Boolean {
        if (!host.linuxSession) {
            val container = host.container!!
            // The save folders of an environment the app made are links to the folder every such environment shares (before Wine starts, so nothing is using them).
            com.skynetemu.app.setup.SharedUserData.linkContainer(container)
            // The shortcut's own Proton/Wine when it chose one that is installed and fits the environment, else the container's.
            val runtime = com.skynetemu.app.setup.WindowsRuntime.forShortcut(activity, host.contentsManager!!, container, host.shortcut)
            com.skynetemu.app.setup.WindowsRuntime.fallbackMessage(runtime)?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
            Log.i("SessionStarter", "Wine ${runtime.version} (" + (if (runtime.fromShortcut) "chosen for the shortcut" else "the environment's" +
                (if (runtime.fallback != com.skynetemu.app.setup.RuntimeFallback.NONE) ", ${runtime.requested} not used: ${runtime.fallback}" else "")) + ")")
            host.wineInfo = WineInfo.fromIdentifier(activity, host.contentsManager, runtime.version)

            host.imageFs!!.setWinePath(host.wineInfo!!.path)
            try {
                host.windowsLaunchPlan = WindowsLaunchPlan.resolve(host.imageFs, container, host.shortcut, host.wineInfo) { GameAdapters.windowsWorkingFolder(it) }
            } catch (error: IllegalArgumentException) {
                Toast.makeText(activity, error.message, Toast.LENGTH_LONG).show()
                return false
            }
        }
        return true
    }

    /** The debug callbacks: Wine/Box64 log dialog and the Winlator logcat logger. */
    fun startLogging(logs: LogSettings) {
        ProcessHelper.removeAllDebugCallbacks()
        if (logs.enableLogs || logs.enableWinlatorLogs) LogView.setFilename(executableName())
        if (logs.enableLogs) {
            val dialog = DebugDialog(activity)
            host.debugDialog = dialog
            ProcessHelper.addDebugCallback(dialog)
        }
        if (logs.enableWinlatorLogs) {
            val logger = WinlatorLogcatLogger(LogView.getWinlatorLogFile(activity))
            host.winlatorLogcatLogger = logger
            logger.start()
            ProcessHelper.addDebugCallback(logger)
        }
    }

    private fun executableName(): String {
        var filename = "wfm.exe"
        val shortcut = host.shortcut
        if (shortcut != null && shortcut.path != null) {
            val cleanPath = shortcut.path.replace("\"", "")
            val lastSlash = cleanPath.lastIndexOf('/')
            val lastBackslash = cleanPath.lastIndexOf('\\')
            val lastSeparator = maxOf(lastSlash, lastBackslash)
            filename = if (lastSeparator != -1) cleanPath.substring(lastSeparator + 1) else cleanPath
        }
        return filename
    }

    /** What the container and the shortcut say about the session: drivers, wrapper, screen size, input, touch mode. */
    class SessionConfig(val screenSize: String, val midiSoundFont: String)

    /** Reads the container, then the shortcut over it. Fills the session's fields; returns what the activity keeps in locals. */
    fun readSessionConfig(): SessionConfig {
        val container = host.container!!
        host.graphicsDriver = container.getGraphicsDriver()
        var graphicsDriverConfig = container.getGraphicsDriverConfig()
        host.audioDriver = Container.normalizeAudioDriver(container.getAudioDriver())
        val midiSoundFont = container.getMIDISoundFont()
        host.dxwrapper = container.getDXWrapper()
        var dxwrapperConfig = container.getDXWrapperConfig()
        var screenSize = container.getScreenSize()
        if (host.desktopSession) {
            // A desktop uses the display's own size (and is drawn at 2x on it, see LinuxDesktop); the container may name another.
            val own = container.getExtra(LinuxDesktop.EXTRA_SCREEN)
            screenSize = if (own.isEmpty()) "native" else own
        }
        host.winHandler!!.setInputType(container.getInputType().toByte())
        host.lc_all = container.getLC_ALL()

        val intent = activity.intent
        Log.d("XServerDisplayActivity", "Intent Extras: " + intent.extras)

        val shortcut = host.shortcut
        if (shortcut != null) {
            shortcut.putExtra("lastRunAt", System.currentTimeMillis().toString())
            shortcut.saveData()

            host.graphicsDriver = shortcut.getExtra("graphicsDriver", container.getGraphicsDriver())
            graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig())
            host.audioDriver = Container.normalizeAudioDriver(shortcut.getExtra("audioDriver", container.getAudioDriver()))
            host.dxwrapper = shortcut.getExtra("dxwrapper", container.getDXWrapper())
            dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig())
            screenSize = if (host.linuxSession) GameProfiles.screenSize(activity, container, shortcut, host.gameProfile)
            else shortcut.getExtra("screenSize", container.getScreenSize())
            host.lc_all = shortcut.getExtra("lc_all", container.getLC_ALL())
            val inputType = shortcut.getExtra("inputType")
            if (!inputType.isEmpty())
                host.winHandler!!.setInputType(inputType.toByte())
            val xinputDisabledString = shortcut.getExtra("disableXinput", "false")
            val xinputDisabledFromShortcut = DesktopFileReader.parseBoolean(xinputDisabledString)

            host.winHandler!!.setXInputDisabled(xinputDisabledFromShortcut)
            val sharpnessEffect = shortcut.getExtra("sharpnessEffect", "None")
            if (sharpnessEffect != "None") {
                val sharpnessLevel = shortcut.getExtra("sharpnessLevel", "100").toDouble()
                val sharpnessDenoise = shortcut.getExtra("sharpnessDenoise", "100").toDouble()
                host.vkbasaltConfig = "effects=" + sharpnessEffect.lowercase(Locale.getDefault()) + ";" + "casSharpness=" +
                    sharpnessLevel / 100 + ";" + "dlsSharpness=" + sharpnessLevel / 100 + ";" + "dlsDenoise=" +
                    sharpnessDenoise / 100 + ";" + "enableOnLaunch=True"
            }
            Log.d("XServerDisplayActivity", "XInput Disabled from Shortcut: $xinputDisabledFromShortcut")

            host.simulateTouchScreen = shortcut.getExtra("simTouchScreen") == "1"
            host.isRelativeMouseMovement = shortcut.getExtra("enableRelativeMouse") == "1"
            host.isMouseDisabled = shortcut.getExtra("disableMouse") == "1"
        }
        host.touchInputMode = if (host.linuxSession) LinuxTouchMode.resolve(container, shortcut, host.gameProfile)
        else TouchInputMode.resolve(container, shortcut, host.gameProfile)
        // The desktop's own windows are made for a mouse and do not answer to touches: a finger is the mouse there.
        if (host.desktopSession && host.touchInputMode == LinuxTouchMode.NATIVE) host.touchInputMode = LinuxTouchMode.MOUSE
        host.simulateTouchScreen = "native" == host.touchInputMode || "touchscreen" == host.touchInputMode

        if (!host.simulateTouchScreen) host.isMouseDisabled = false
        // The Mouse panel was wired before the session flag and the touch mode were known: rebuild its label, modes and switches.
        sidebarMousePresenter.refreshForSession()
        host.graphicsDriverConfig = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(graphicsDriverConfig)
        host.dxwrapperConfig = DXVKConfigDialog.parseConfig(dxwrapperConfig)
        return SessionConfig(screenSize, midiSoundFont)
    }

    /** A 32-bit Wine extracts syswow64 files into system32 (Windows only). */
    fun installExtractListener() {
        if (!host.linuxSession && !host.wineInfo!!.isWin64) {
            host.onExtractFileListener = OnExtractFileListener { file, _ ->
                val path = file.path
                if (path.contains("system32/")) null else File(path.replace("syswow64/", "system32/"))
            }
        }
    }

    fun showPreloader() {
        val removeLoadingBarWhenBootingGames = PreferenceManager.getDefaultSharedPreferences(activity)
            .getBoolean("remove_loading_bar_when_booting_games", false)
        if (!removeLoadingBarWhenBootingGames) host.preloaderDialog!!.show(R.string.starting_up)
    }

    /** The input controls manager, the display settings and the X server, then the window listeners. */
    fun createXServer(screenSizeIn: String) {
        var screenSize = screenSizeIn
        host.inputControlsManager = InputControlsManager(activity)
        val shortcut = host.shortcut
        val container = host.container!!
        val useDisplayX = host.isDisplayXEnabled()
        host.performanceMode = if (shortcut != null) shortcut.getDisplayXPerformanceMode() else container.getDisplayXPerformanceMode()
        host.presentRR = if (shortcut != null) shortcut.getDisplayXPresentAtRefreshRate() else container.getDisplayXPresentAtRefreshRate()
        host.backPressure = if (shortcut != null) shortcut.getDisplayXBackPressure() else container.getDisplayXBackPressure()
        host.precisePresentation = if (shortcut != null) shortcut.getDisplayXPrecisePresentation() else container.getDisplayXPrecisePresentation()
        host.textureFilter = if (shortcut != null) shortcut.getRendererFilterMode() else container.getRendererFilterMode()
        if (host.textureFilter != 1) host.textureFilter = 0
        val displayxConfig = KeyValueSet()
        displayxConfig.put("trueDisplayX", if (if (shortcut != null) shortcut.getTrueDisplayX() else container.getTrueDisplayX()) "1" else "0")
        displayxConfig.put("performanceMode", if (host.performanceMode) "1" else "0")
        displayxConfig.put("surfaceFormat", selectedSurfaceFormat())
        displayxConfig.put("presentRR", if (host.presentRR) "1" else "0")
        displayxConfig.put("backPressure", if (host.backPressure) "1" else "0")
        displayxConfig.put("precisePresentation", if (host.precisePresentation) "1" else "0")
        if ("native" == screenSize.trim { it <= ' ' }) screenSize = nativeScreenSize()
        val server = DisplayServers.forSession(host.linuxSession)
            .createServer(ScreenInfo(screenSize), if (useDisplayX) "displayx" else "egl", displayxConfig)
        host.xServer = server
        server.setNativeMouseInput(host.linuxSession)
        if (host.linuxSession) {
            linuxSessionStarter.configureRandr()
        }
        server.setWinHandler(host.winHandler)
        server.desktopSession = host.desktopSession
        server.windowManager.desktopSession = host.desktopSession
        if (host.linuxSession) {
            linuxSessionStarter.configureExtensions()
        }
        server.setRelativeMouseMovement(host.isRelativeMouseMovement)
        displayRefresh.advertisePanelRefreshRates()

        // The "no window after a minute" watchdog (Linux) and the X server's window listeners: see WindowEvents.
        if (host.linuxSession) windowEvents.startNoWindowWatchdog()
        windowEvents.registerWindowListener()
    }

    private fun selectedSurfaceFormat(): String {
        val shortcut = host.shortcut
        if (shortcut != null) return shortcut.getSurfaceFormat()
        val container = host.container
        return if (container != null) container.getSurfaceFormat() else "rgba8"
    }

    /** The device's display in pixels, wide side first, as "WxH": what a container whose size is "native" renders at. */
    private fun nativeScreenSize(): String {
        val bounds = activity.windowManager.maximumWindowMetrics.bounds
        val width = maxOf(bounds.width(), bounds.height())
        val height = minOf(bounds.width(), bounds.height())
        return "${width}x$height"
    }

    /** Loads the container's MIDI sound font in the background; a failure is ignored, as before. */
    fun loadMidi(midiSoundFont: String) {
        if (midiSoundFont != "") {
            try {
                val stream: InputStream? = if (midiSoundFont == MidiManager.DEFAULT_SF2_FILE) {
                    activity.assets.open(MidiManager.SF2_ASSETS_DIR + "/" + midiSoundFont)
                } else {
                    null
                }
                val callback = object : MidiManager.OnMidiLoadedCallback {
                    override fun onSuccess(soundbank: SF2Soundbank) {
                        val midiHandler = MidiHandler()
                        host.midiHandler = midiHandler
                        midiHandler.setSoundBank(soundbank)
                        midiHandler.start()
                    }

                    override fun onFailed(e: Exception) {
                        if (stream != null) {
                            try {
                                stream.close()
                            } catch (e2: Exception) {
                            }
                        }
                    }
                }
                if (midiSoundFont == MidiManager.DEFAULT_SF2_FILE) {
                    MidiManager.load(stream, callback)
                } else {
                    MidiManager.load(File(MidiManager.getSoundFontDir(activity), midiSoundFont), callback)
                }
            } catch (e: Exception) {
            }
        }
    }

    /** The notification, the UI setup on the UI thread (after a portrait rotation when the screen is tall), then the program on a worker. */
    fun launch() {
        sessionNotification.post()

        val runnable = Runnable {
            uiSetup.setup()
            host.applyCursorVisibility()
            sidebarInputPresenter.setupSidebarControls()
            sidebarInputPresenter.simulateConfirmInputControlsDialog()
            // The platform of the container starts the program (it calls back startLinuxEnvironment or startWindowsEnvironment).
            Executors.newSingleThreadExecutor().execute {
                com.skynetemu.app.steamlibrary.SteamUpdates.beforeSession(activity)
                AppPlatforms.forProgram(host.container!!, host.shortcut?.path).launcher().start(activity)
            }
        }

        val begin = Runnable {
            if (activity.isFinishing || activity.isDestroyed || host.exiting) return@Runnable
            val screen = host.xServer!!.screenInfo
            if (screen.height > screen.width) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                host.setConfigChangedCallback(runnable)
            } else runnable.run()
        }
        rendererChoice.resolveThenBegin(begin)
    }
}
