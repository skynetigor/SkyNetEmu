package com.skynetemu.app.session

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.view.View
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import com.winlator.cmod.XServerDisplayActivity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contentdialog.DebugDialog
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.KeyValueSet
import com.winlator.cmod.core.OnExtractFileListener
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WineRequestHandler
import com.winlator.cmod.core.WinlatorLogcatLogger
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.SteamConsoleBridge
import com.winlator.cmod.linux.SteamGameLaunchMonitor
import com.winlator.cmod.midi.MidiHandler
import com.winlator.cmod.perf.PerformanceSession
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.winhandler.TaskManagerSidebar
import com.winlator.cmod.winhandler.WinHandler
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.xenvironment.XEnvironment
import com.winlator.cmod.xenvironment.components.GuestProgramLauncherComponent
import com.winlator.cmod.xserver.Window
import com.winlator.cmod.xserver.XServer
import java.util.HashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The adapters that connect the session collaborators to [XServerDisplayActivity]: one small class per host interface, each
 * reading the activity's CURRENT field at the moment of every call (nothing is copied when the adapter is built, because the
 * activity is constructed before `onCreate` assigns most of its fields). They replace the anonymous host objects the activity
 * used to declare inline; the getters are the same one-line reads. The activity's fields they read are public for that reason.
 */
object ActivitySessionHosts {
    class DisplayRefreshAdapter(private val a: XServerDisplayActivity) : DisplayRefreshHost {
        override val activity: AppCompatActivity get() = a
        override val xServer: XServer? get() = a.xServer
        override val xServerView: XServerRendererView? get() = a.xServerView
    }

    class SessionNotificationAdapter(private val a: XServerDisplayActivity) : SessionNotificationHost {
        override val activity: AppCompatActivity get() = a
        override val notificationChannelId: String get() = XServerDisplayActivity.NOTIFICATION_CHANNEL_ID
        override val notificationId: Int get() = XServerDisplayActivity.NOTIFICATION_ID
    }

    class RendererChoiceAdapter(private val a: XServerDisplayActivity) : RendererChoiceHost {
        override val activity: AppCompatActivity get() = a
        override val container: Container? get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val graphicsDriverConfig: HashMap<String, String>? get() = a.graphicsDriverConfig
        override val preloaderDialog: PreloaderDialog? get() = a.preloaderDialog
        override val exiting: Boolean get() = a.exiting.get()
        override val linuxSession: Boolean get() = a.linuxSession

        override fun isLinuxNativeOutput(): Boolean = a.isLinuxNativeOutput()
        override fun useEglRenderer(): Boolean = a.useEglRenderer()
        override fun isDisplayXEnabled(): Boolean = a.isDisplayXEnabled()
        override fun exit() = a.exit()
    }

    class UiSetupAdapter(private val a: XServerDisplayActivity) : UiSetupHost {
        override val activity: AppCompatActivity get() = a
        override val xServer: XServer? get() = a.xServer
        override val container: Container? get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val preferences: SharedPreferences? get() = a.preferences
        override val gameProfile: GameProfiles.Effective? get() = a.gameProfile
        override val linuxSession: Boolean get() = a.linuxSession
        override val steamClientSession: Boolean get() = a.steamClientSession
        override val cursorLock: Boolean get() = a.cursorLock
        override val isMouseDisabled: Boolean get() = a.isMouseDisabled
        override val simulateTouchScreen: Boolean get() = a.simulateTouchScreen
        override val touchInputMode: String get() = a.touchInputMode
        override val paused: Boolean get() = a.pauseOverlay.isPaused
        override val timeoutHandler: Handler get() = a.timeoutHandler
        override val hideControlsRunnable: Runnable? get() = a.hideControlsRunnable
        override val drawerLayout: DrawerLayout? get() = a.drawerLayout
        override val inputControlsManager: InputControlsManager? get() = a.inputControlsManager
        override var xServerView: XServerRendererView?
            get() = a.xServerView
            set(value) { a.xServerView = value }
        override var touchpadView: TouchpadView?
            get() = a.touchpadView
            set(value) { a.touchpadView = value }
        override var inputControlsView: InputControlsView?
            get() = a.inputControlsView
            set(value) { a.inputControlsView = value }
        override var globalCursorSpeed: Float
            get() = a.globalCursorSpeed
            set(value) { a.globalCursorSpeed = value }
        override var gameWindowZoomConfigured: Boolean
            get() = a.gameWindowZoomConfigured
            set(value) { a.gameWindowZoomConfigured = value }

        override fun isDisplayXEnabled(): Boolean = a.isDisplayXEnabled()
        override fun isLinuxNativeOutput(): Boolean = a.isLinuxNativeOutput()
        override fun useEglRenderer(): Boolean = a.useEglRenderer()
        override fun sessionSetting(name: String): String = a.sessionSetting(name)
        override fun applyCursorVisibility() = a.applyCursorVisibility()
    }

    class WindowsEnvironmentSetupAdapter(private val a: XServerDisplayActivity) : WindowsEnvironmentSetup.Host {
        override val activity: Activity get() = a
        override val container: Container get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val imageFs: ImageFs get() = a.imageFs
        override val xServer: XServer get() = a.xServer
        override val winHandler: WinHandler get() = a.winHandler
        override val contentsManager: ContentsManager get() = a.contentsManager
        override val preferences: SharedPreferences get() = a.preferences
        override val wineInfo: WineInfo? get() = a.wineInfo
        override val windowsLaunchPlan: WindowsLaunchPlan? get() = a.windowsLaunchPlan
        override val dxwrapper: String get() = a.dxwrapper
        override val dxwrapperConfig: KeyValueSet get() = a.dxwrapperConfig
        override val graphicsDriverConfig: HashMap<String, String?> get() = a.graphicsDriverConfig
        override val graphicsDriver: String get() = a.graphicsDriver
        override val audioDriver: String get() = a.audioDriver
        override val lcAll: String get() = a.lc_all
        override val vkbasaltConfig: String get() = a.vkbasaltConfig
        override val firstTimeBoot: Boolean get() = a.firstTimeBoot
        override val onExtractFileListener: OnExtractFileListener? get() = a.onExtractFileListener
        override val wineCpuTopologyValue: String get() = a.wineCpuTopologyValue
        override val envVars: EnvVars get() = a.envVars
        override val overrideEnvVars: EnvVars get() = a.getOverrideEnvVars()
        override val rawOverrideEnvVars: EnvVars? get() = a.overrideEnvVars
        override val preloaderDialog: PreloaderDialog get() = a.preloaderDialog
        override val wineRequestHandler: WineRequestHandler? get() = a.wineRequestHandler
        override val linuxSession: Boolean get() = a.linuxSession

        override fun setEnvironment(environment: XEnvironment) { a.environment = environment }
        override fun clearDxwrapperConfig() { a.dxwrapperConfig = null }
        override fun startGameSessionRecording() = a.startGameSessionRecording()
        override fun setPerformanceGuestRoot(pid: Int) { a.performanceSession?.setGuestRoot(pid) }
        override fun onWineProgramExit(launcher: GuestProgramLauncherComponent, status: Int) = a.onWineProgramExit(launcher, status)
        override fun showProgramExitDialog(message: String?) = a.showProgramExitDialog(message)
        override fun exit() = a.exit()
    }

    class SidebarAdapter(private val a: XServerDisplayActivity) : SidebarHost {
        override val activity: Activity get() = a
        override val container: Container? get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val linuxSession: Boolean get() = a.linuxSession
        override val xServerView: XServerRendererView? get() = a.xServerView
        override val gameProfile: GameProfiles.Effective? get() = a.gameProfile
        override val performanceSession: PerformanceSession? get() = a.performanceSession
        override val gameWindowZoomConfigured: Boolean get() = a.gameWindowZoomConfigured
        override fun sessionSetting(name: String): String = a.sessionSetting(name)
    }

    class SidebarInputAdapter(private val a: XServerDisplayActivity) : SidebarInputHost {
        override val activity: Activity get() = a
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override val inputControlsManager: InputControlsManager? get() = a.inputControlsManager
        override val touchpadView: TouchpadView? get() = a.touchpadView
        override val winHandler: WinHandler? get() = a.winHandler
        override val preferences: SharedPreferences get() = a.preferences
        override val timeoutHandler: Handler get() = a.timeoutHandler
        override val hideControlsRunnable: Runnable? get() = a.hideControlsRunnable
        override val globalCursorSpeed: Float get() = a.globalCursorSpeed
        override val isDarkMode: Boolean get() = a.isDarkMode
        override val shortcut: Shortcut? get() = a.shortcut
        override val container: Container? get() = a.container
        override fun launchControlsEditor(intent: Intent) = a.controlsEditorActivityResultLauncher.launch(intent)
    }

    class InputAdapter(private val a: XServerDisplayActivity) : InputHostContext {
        override val activity: Activity get() = a
        override val xServer: XServer? get() = a.xServer
        override val xServerView: XServerRendererView? get() = a.xServerView
        override val winHandler: WinHandler? get() = a.winHandler
        override val touchpadView: TouchpadView? get() = a.touchpadView
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override val touchInputMode: String get() = a.touchInputMode
        override val isPaused: Boolean get() = a.pauseOverlay.isPaused
    }

    class LinuxKeyboardAdapter(private val a: XServerDisplayActivity) : LinuxKeyboardHost {
        override val activity: AppCompatActivity get() = a
        override val handler: Handler? get() = a.handler
        override val xServer: XServer? get() = a.xServer
        override val touchpadView: TouchpadView? get() = a.touchpadView
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override val desktopSession: Boolean get() = a.desktopSession
        override val steamSession: Boolean get() = a.steamSession
        override val linuxRuntimeId: String get() = a.linuxRuntime.id
        override fun linuxSetting(name: String): String = a.linuxSetting(name)
        override fun hideInputControls() = a.sidebarInputPresenter.hideInputControls()
        override fun showDefaultVirtualGamepad() = a.sidebarInputPresenter.showDefaultVirtualGamepad()
    }

    class LinuxSessionStarterAdapter(private val a: XServerDisplayActivity) : LinuxSessionStarterHost {
        override val activity: AppCompatActivity get() = a
        override val handler: Handler? get() = a.handler
        override val imageFs: ImageFs? get() = a.imageFs
        override val container: Container? get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val xServer: XServer? get() = a.xServer
        override var desktopSession: Boolean
            get() = a.desktopSession
            set(value) { a.desktopSession = value }
        override val steamClientSession: Boolean get() = a.steamClientSession
        override var linuxRuntime: LinuxRuntime.Installed?
            get() = a.linuxRuntime
            set(value) { a.linuxRuntime = value }
        override val gameProfile: GameProfiles.Effective? get() = a.gameProfile
        override val linuxSession: Boolean get() = a.linuxSession
        override val exiting: Boolean get() = a.exiting.get()
        override val performanceSession: PerformanceSession? get() = a.performanceSession
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override val preloaderDialog: PreloaderDialog? get() = a.preloaderDialog
        override var environment: XEnvironment?
            get() = a.environment
            set(value) { a.environment = value }
        override var steamGameLaunchMonitor: SteamGameLaunchMonitor?
            get() = a.steamGameLaunchMonitor
            set(value) { a.steamGameLaunchMonitor = value }
        override var steamConsoleBridge: SteamConsoleBridge?
            get() = a.steamConsoleBridge
            set(value) { a.steamConsoleBridge = value }
        override var liftedUi: WebView?
            get() = a.liftedUi
            set(value) { a.liftedUi = value }

        override fun selectedRendererDriverId(): String? = a.rendererChoice.selectedRendererDriverId()
        override fun isLinuxNativeOutput(): Boolean = a.isLinuxNativeOutput()
        override val controlsTurnedOff: Boolean get() = a.sidebarInputPresenter.controlsTurnedOff
        override fun showDefaultVirtualGamepad() = a.sidebarInputPresenter.showDefaultVirtualGamepad()
        override fun restoreStoredShowControls() = a.sidebarInputPresenter.restoreStoredShowControls()
        override fun showProgramExitDialog(message: String) = a.showProgramExitDialog(message)
        override fun exit() = a.exit()
        override fun relaunch(intent: android.content.Intent) = a.relaunch(intent)
    }

    class SidebarMouseAdapter(private val a: XServerDisplayActivity) : SidebarMouseHost {
        override val activity: Activity get() = a
        override val container: Container? get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val linuxSession: Boolean get() = a.linuxSession
        override val xServer: XServer? get() = a.xServer
        override val touchpadView: TouchpadView? get() = a.touchpadView
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override var touchInputMode: String
            get() = a.touchInputMode
            set(value) { a.touchInputMode = value }
        override var simulateTouchScreen: Boolean
            get() = a.simulateTouchScreen
            set(value) { a.simulateTouchScreen = value }
        override var isMouseDisabled: Boolean
            get() = a.isMouseDisabled
            set(value) { a.isMouseDisabled = value }
        override var isRelativeMouseMovement: Boolean
            get() = a.isRelativeMouseMovement
            set(value) { a.isRelativeMouseMovement = value }
        override fun applyCursorVisibility() = a.applyCursorVisibility()
    }

    class SidebarScreenToolsAdapter(private val a: XServerDisplayActivity) : SidebarScreenToolsHost {
        override val activity: Activity get() = a
        override val xServer: XServer? get() = a.xServer
        override val xServerView: XServerRendererView? get() = a.xServerView
        override val touchpadView: TouchpadView? get() = a.touchpadView
        override fun closeDrawers() = a.drawerLayout.closeDrawers()
        override fun enterPipMode() = a.enterPipMode()
    }

    class SidebarSessionToolsAdapter(private val a: XServerDisplayActivity) : SidebarSessionToolsHost {
        override val activity: Activity get() = a
        override val debugDialog: DebugDialog? get() = a.debugDialog
        override var taskManagerSidebar: TaskManagerSidebar?
            get() = a.taskManagerSidebar
            set(value) { a.taskManagerSidebar = value }
        override fun createTaskManagerSidebar(panel: View): TaskManagerSidebar = TaskManagerSidebar(a, panel)
        override fun openPanel(parentId: Int, subId: Int) = a.sidebarPanels.open(parentId, subId)
        override fun closeDrawers() = a.drawerLayout.closeDrawers()
        override fun exit() = a.exit()
    }

    class SidebarQuickActionsAdapter(private val a: XServerDisplayActivity) : SidebarQuickActionsHost {
        override val activity: Activity get() = a
        override fun togglePause() = a.pauseOverlay.setPaused(!a.pauseOverlay.isPaused)
        override fun showKeyboard() = AppUtils.showKeyboard(a)
        override fun showVibrationDialog() = a.showVibrationDialog()
        override fun closeDrawers() = a.drawerLayout.closeDrawers()
    }

    class FrameRatingAdapter(private val a: XServerDisplayActivity) : FrameRatingHost {
        override val xServer: XServer? get() = a.xServer
        override val xServerView: XServerRendererView? get() = a.xServerView
        override val linuxSession: Boolean get() = a.linuxSession
        override val desktopSession: Boolean get() = a.desktopSession
        override var directRendererWindow: Boolean
            get() = a.directRendererWindow
            set(value) { a.directRendererWindow = value }
        override fun isSessionApplicationWindow(window: Window): Boolean = a.isSessionApplicationWindow(window)
        override fun isInsideSessionApplicationWindow(window: Window): Boolean = a.isInsideSessionApplicationWindow(window)
        override fun runOnUiThread(action: Runnable) = a.runOnUiThread(action)
    }

    class WindowEventsAdapter(private val a: XServerDisplayActivity) : WindowEventsHost {
        override val activity: AppCompatActivity get() = a
        override val handler: Handler? get() = a.handler
        override val xServer: XServer? get() = a.xServer
        override val preloaderDialog: PreloaderDialog? get() = a.preloaderDialog
        override val container: Container? get() = a.container
        override val shortcut: Shortcut? get() = a.shortcut
        override val preferences: SharedPreferences? get() = a.preferences
        override val linuxSession: Boolean get() = a.linuxSession
        override val desktopSession: Boolean get() = a.desktopSession
        override val simulateTouchScreen: Boolean get() = a.simulateTouchScreen
        override val exiting: Boolean get() = a.exiting.get()
        override fun linuxSetting(name: String): String = a.linuxSetting(name)
        override fun isDisplayXEnabled(): Boolean = a.isDisplayXEnabled()
        override fun isSessionApplicationWindow(window: Window): Boolean = a.isSessionApplicationWindow(window)
        override fun applyCursorVisibility() = a.applyCursorVisibility()
        override fun assignTaskAffinity(window: Window) = a.assignTaskAffinity(window)
    }

    class SessionHostAdapter(private val a: XServerDisplayActivity) : SessionHostContext {
        override val activity: AppCompatActivity get() = a
        override val xServer: XServer? get() = a.xServer
        override val xServerView: XServerRendererView? get() = a.xServerView
        override val environment: XEnvironment? get() = a.environment
        override val winHandler: WinHandler? get() = a.winHandler
        override val touchpadView: TouchpadView? get() = a.touchpadView
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override val taskManagerSidebar: TaskManagerSidebar? get() = a.taskManagerSidebar
        override val performanceSession: PerformanceSession? get() = a.performanceSession
        override val playtimeTracker: PlaytimeTracker? get() = a.playtimeTracker
        override val exiting: AtomicBoolean get() = a.exiting
        override val paused: Boolean get() = a.pauseOverlay.isPaused
        override val linuxSession: Boolean get() = a.linuxSession
        override val desktopSession: Boolean get() = a.desktopSession
        override val cursorLock: Boolean get() = a.cursorLock
        override val preloaderDialog: PreloaderDialog? get() = a.preloaderDialog
        override val shortcut: Shortcut? get() = a.shortcut
        override val midiHandler: MidiHandler? get() = a.midiHandler
        override val wineRequestHandler: WineRequestHandler? get() = a.wineRequestHandler
        override val steamGameLaunchMonitor: SteamGameLaunchMonitor? get() = a.steamGameLaunchMonitor
        override val steamConsoleBridge: SteamConsoleBridge? get() = a.steamConsoleBridge
        override var liftedUi: WebView?
            get() = a.liftedUi
            set(value) { a.liftedUi = value }
        override var winlatorLogcatLogger: WinlatorLogcatLogger?
            get() = a.winlatorLogcatLogger
            set(value) { a.winlatorLogcatLogger = value }
        override val notificationId: Int get() = XServerDisplayActivity.NOTIFICATION_ID
        override fun stopWatchingRealMouse() = a.inputHost.stopWatchingRealMouse()
    }

    class SessionStarterAdapter(private val a: XServerDisplayActivity) : SessionStarterHost {
        override val activity: XServerDisplayActivity get() = a
        override var preloaderDialog: PreloaderDialog?
            get() = a.preloaderDialog
            set(value) { a.preloaderDialog = value }
        override var preferences: SharedPreferences?
            get() = a.preferences
            set(value) { a.preferences = value }
        override var cursorLock: Boolean
            get() = a.cursorLock
            set(value) { a.cursorLock = value }
        override var isDarkMode: Boolean
            get() = a.isDarkMode
            set(value) { a.isDarkMode = value }
        override var handler: Handler?
            get() = a.handler
            set(value) { a.handler = value }
        override var playtimeTracker: PlaytimeTracker?
            get() = a.playtimeTracker
            set(value) { a.playtimeTracker = value }
        override var hideControlsRunnable: Runnable?
            get() = a.hideControlsRunnable
            set(value) { a.hideControlsRunnable = value }
        override var contentsManager: ContentsManager?
            get() = a.contentsManager
            set(value) { a.contentsManager = value }
        override val inputControlsView: InputControlsView? get() = a.inputControlsView
        override var drawerLayout: DrawerLayout?
            get() = a.drawerLayout
            set(value) { a.drawerLayout = value }
        override val sidebarPanels: SidebarPanels get() = a.sidebarPanels
        override var imageFs: ImageFs?
            get() = a.imageFs
            set(value) { a.imageFs = value }
        override var winHandler: WinHandler?
            get() = a.winHandler
            set(value) { a.winHandler = value }
        override var wineRequestHandler: WineRequestHandler?
            get() = a.wineRequestHandler
            set(value) { a.wineRequestHandler = value }
        override var container: Container?
            get() = a.container
            set(value) { a.container = value }
        override var shortcut: Shortcut?
            get() = a.shortcut
            set(value) { a.shortcut = value }
        override var linuxSession: Boolean
            get() = a.linuxSession
            set(value) { a.linuxSession = value }
        override var steamClientSession: Boolean
            get() = a.steamClientSession
            set(value) { a.steamClientSession = value }
        override var steamSession: Boolean
            get() = a.steamSession
            set(value) { a.steamSession = value }
        override var desktopSession: Boolean
            get() = a.desktopSession
            set(value) { a.desktopSession = value }
        override var gameProfile: GameProfiles.Effective?
            get() = a.gameProfile
            set(value) { a.gameProfile = value }
        override var wineCpuTopologyValue: String
            get() = a.wineCpuTopologyValue
            set(value) { a.wineCpuTopologyValue = value }
        override var firstTimeBoot: Boolean
            get() = a.firstTimeBoot
            set(value) { a.firstTimeBoot = value }
        override var wineInfo: WineInfo?
            get() = a.wineInfo
            set(value) { a.wineInfo = value }
        override var windowsLaunchPlan: WindowsLaunchPlan?
            get() = a.windowsLaunchPlan
            set(value) { a.windowsLaunchPlan = value }
        override var debugDialog: DebugDialog?
            get() = a.debugDialog
            set(value) { a.debugDialog = value }
        override var winlatorLogcatLogger: WinlatorLogcatLogger?
            get() = a.winlatorLogcatLogger
            set(value) { a.winlatorLogcatLogger = value }
        override var graphicsDriver: String
            get() = a.graphicsDriver
            set(value) { a.graphicsDriver = value }
        override var graphicsDriverConfig: HashMap<String, String>?
            get() = a.graphicsDriverConfig
            set(value) { a.graphicsDriverConfig = value }
        override var audioDriver: String
            get() = a.audioDriver
            set(value) { a.audioDriver = value }
        override var dxwrapper: String
            get() = a.dxwrapper
            set(value) { a.dxwrapper = value }
        override var dxwrapperConfig: KeyValueSet?
            get() = a.dxwrapperConfig
            set(value) { a.dxwrapperConfig = value }
        override var lc_all: String
            get() = a.lc_all
            set(value) { a.lc_all = value }
        override var vkbasaltConfig: String
            get() = a.vkbasaltConfig
            set(value) { a.vkbasaltConfig = value }
        override var simulateTouchScreen: Boolean
            get() = a.simulateTouchScreen
            set(value) { a.simulateTouchScreen = value }
        override var isRelativeMouseMovement: Boolean
            get() = a.isRelativeMouseMovement
            set(value) { a.isRelativeMouseMovement = value }
        override var isMouseDisabled: Boolean
            get() = a.isMouseDisabled
            set(value) { a.isMouseDisabled = value }
        override var touchInputMode: String
            get() = a.touchInputMode
            set(value) { a.touchInputMode = value }
        override var onExtractFileListener: OnExtractFileListener?
            get() = a.onExtractFileListener
            set(value) { a.onExtractFileListener = value }
        override var inputControlsManager: InputControlsManager?
            get() = a.inputControlsManager
            set(value) { a.inputControlsManager = value }
        override var xServer: XServer?
            get() = a.xServer
            set(value) { a.xServer = value }
        override var performanceMode: Boolean
            get() = a.performanceMode
            set(value) { a.performanceMode = value }
        override var presentRR: Boolean
            get() = a.presentRR
            set(value) { a.presentRR = value }
        override var backPressure: Boolean
            get() = a.backPressure
            set(value) { a.backPressure = value }
        override var precisePresentation: Boolean
            get() = a.precisePresentation
            set(value) { a.precisePresentation = value }
        override var textureFilter: Int
            get() = a.textureFilter
            set(value) { a.textureFilter = value }
        override var midiHandler: MidiHandler?
            get() = a.midiHandler
            set(value) { a.midiHandler = value }
        override val exiting: Boolean get() = a.exiting.get()
        override fun isDisplayXEnabled(): Boolean = a.isDisplayXEnabled()
        override fun applyCursorVisibility() = a.applyCursorVisibility()
        override fun setConfigChangedCallback(callback: Runnable) = a.setConfigChangedCallback(callback)
    }
}
