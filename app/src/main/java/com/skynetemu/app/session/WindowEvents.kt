package com.skynetemu.app.session

import android.content.SharedPreferences
import android.os.Handler
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GpuDriverType
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.telemetry.GameSessionRecorder
import com.winlator.cmod.xserver.Property
import com.winlator.cmod.xserver.Window
import com.winlator.cmod.xserver.WindowManager
import com.winlator.cmod.xserver.XServer

/** What [WindowEvents] reads from the session. Every getter reads the activity's current value at the moment of the call. */
interface WindowEventsHost {
    val activity: AppCompatActivity
    val handler: Handler?
    val xServer: XServer?
    val preloaderDialog: PreloaderDialog?
    val container: Container?
    val shortcut: Shortcut?
    val preferences: SharedPreferences?
    val linuxSession: Boolean
    val desktopSession: Boolean
    val simulateTouchScreen: Boolean
    val exiting: Boolean

    fun linuxSetting(name: String): String
    fun isDisplayXEnabled(): Boolean
    fun isSessionApplicationWindow(window: Window): Boolean
    fun applyCursorVisibility()
    fun assignTaskAffinity(window: Window)
}

/**
 * What the session does when the X server's windows change: the Linux "no window after a minute" watchdog, the window
 * modification listener (first window drawn, frame rating window, keyboard focus of a Linux session, task affinity), and the
 * two output decisions the renderer choice reads ([isLinuxNativeOutput], [useEglRenderer]). Moved out of
 * XServerDisplayActivity as it was; the activity registers both at the lines they used to be inline in `onCreate`.
 */
class WindowEvents(private val host: WindowEventsHost, private val frameRatingTracker: FrameRatingTracker) {
    /** Set when the first application window has drawn (used by the watchdog and the listener only). */
    private var winStarted = false

    /**
     * A game that runs (it can be heard) but whose window the session never recognised as drawn would keep the loading screen up for
     * good. After a minute it goes anyway, and the windows the X server has are logged so that the reason can be found.
     * The caller guards it with the Linux session check, as before.
     */
    fun startNoWindowWatchdog() {
        host.handler!!.postDelayed({
            if (winStarted || host.exiting || host.activity.isFinishing || host.activity.isDestroyed) return@postDelayed
            val windows = StringBuilder()
            try {
                for (w in host.xServer!!.windowManager.rootWindow.children)
                    windows.append(" id=0x").append(Integer.toHexString(w.id)).append(' ').append(w.width).append('x').append(w.height)
                            .append(if (w.isMappedTopLevel) " mapped" else " unmapped").append(';')
            } catch (e: RuntimeException) {
                windows.append(" (cannot list: ").append(e).append(')')
            }
            Log.w("LinuxStartup", "stage=no_window_after_60s windows:$windows")
            host.preloaderDialog!!.closeOnUiThread()
        }, 60_000)
    }

    fun registerWindowListener() {
        host.xServer!!.windowManager.addOnWindowModificationListener(object : WindowManager.OnWindowModificationListener {
            private fun onApplicationWindowDrawn(window: Window) {
                if (!winStarted && host.isSessionApplicationWindow(window)) {
                    if (!host.simulateTouchScreen && (host.linuxSession || !host.preferences!!.getBoolean("touchscreen_toggle", false))) {
                        // A finger is its own pointer, in either direct-touch mode: no cursor to draw.
                        host.applyCursorVisibility()
                    }
                    host.preloaderDialog!!.closeOnUiThread()
                    winStarted = true
                    if (host.linuxSession) LinuxSessionStarter.stage("first_window_content")
                    GameSessionRecorder.onWindow()
                }
            }

            override fun onUpdateWindowContentDirect(window: Window, drawable: com.winlator.cmod.xserver.Drawable) {
                // A frame handed over as a dma-buf (or a hardware buffer) is the program drawing too. The renderer
                // counts the frame for the HUD itself; what is left to do is to pick the window it counts.
                onApplicationWindowDrawn(window)
                frameRatingTracker.selectFrameRatingWindowOfLinuxSession(window, true)
            }

            override fun onUpdateWindowContent(window: Window) {
                onApplicationWindowDrawn(window)
                frameRatingTracker.selectFrameRatingWindowOfLinuxSession(window, false)

                frameRatingTracker.onWindowContentUpdated(window)
            }

            override fun onMapWindow(window: Window) {
                host.assignTaskAffinity(window)
                // No window manager runs in a Linux session, so nothing would hand the keyboard to a window that
                // has just opened. A toolkit waits to be told: SDL keeps no keyboard focus and drops every key,
                // and only a program that asks for the focus itself (BeamNG does) ever gets one. So the server
                // gives it, the way a window manager would.
                if (host.linuxSession && !host.desktopSession && window.isMappedTopLevel && window.acceptsAutomaticFocus()) {
                    host.xServer!!.windowManager.setFocus(window, WindowManager.FocusRevertTo.POINTER_ROOT)
                }
            }

            override fun onModifyWindowProperty(window: Window, property: Property) {
                frameRatingTracker.changeFrameRatingVisibility(window, property)
            }

            override fun onUnmapWindow(window: Window) {
                restoreFocusOfLinuxSession()
            }

            override fun onDestroyWindow(window: Window) {
                frameRatingTracker.changeFrameRatingVisibility(window, null)
                restoreFocusOfLinuxSession()
            }

            /**
             * When the focused window goes away (Steam's achievement toast takes the focus, then closes), X reverts the
             * focus to nothing, and a window manager would hand it back. Without one the game keeps no focus: SDL
             * drops its gamepad and keyboard input and Feral's games pause.
             */
            private fun restoreFocusOfLinuxSession() {
                if (!host.linuxSession || host.desktopSession) return
                val windowManager = host.xServer!!.windowManager
                val focused = windowManager.focusedWindow
                if (focused != null && focused !== windowManager.rootWindow
                        && focused.mapState == Window.MapState.VIEWABLE) return
                val previous = windowManager.previouslyFocusedViewableWindow
                if (previous != null) windowManager.setFocus(previous, WindowManager.FocusRevertTo.POINTER_ROOT)
            }
        })
    }

    fun isLinuxNativeOutput(): Boolean =
        host.linuxSession && host.container != null && "native" == linuxVulkanPresent()

    /** Saved native present, or software when this GPU has no Turnip build. */
    private fun linuxVulkanPresent(): String =
        GpuDriverType.linuxVulkanPresent(host.activity, host.linuxSetting(LinuxSession.EXTRA_VULKAN_PRESENT))

    fun useEglRenderer(): Boolean {
        val shortcut = host.shortcut
        val storedNative = if (shortcut != null) shortcut.rendererNative else host.container.let { it != null && it.rendererNative }
        return RendererPolicy.egl(host.linuxSession, isLinuxNativeOutput(), host.isDisplayXEnabled(), storedNative)
    }
}
