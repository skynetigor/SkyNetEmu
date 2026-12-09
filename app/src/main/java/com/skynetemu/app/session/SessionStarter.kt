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
import java.io.File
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
}

/**
 * The start-up sequence of the session activity's onCreate, in phases. Moved out of XServerDisplayActivity as it was: the activity
 * calls the phases at the same points, in the same order, on the same thread (UI), and keeps the early returns that call finish().
 */
class SessionStarter(
    private val host: SessionStarterHost,
    private val displayRefresh: DisplayRefresh,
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
}
