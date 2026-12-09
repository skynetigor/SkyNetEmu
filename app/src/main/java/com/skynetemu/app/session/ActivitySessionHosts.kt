package com.skynetemu.app.session

import android.content.SharedPreferences
import android.os.Handler
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import com.winlator.cmod.XServerDisplayActivity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.xserver.XServer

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
}
