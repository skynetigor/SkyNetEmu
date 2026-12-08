package com.skynetemu.app.session

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.util.Rational
import androidx.appcompat.app.AppCompatActivity
import com.winlator.cmod.core.ProcessHelper
import com.winlator.cmod.perf.GameModeSignal
import com.winlator.cmod.perf.PerformanceSession
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.winhandler.TaskManagerSidebar
import com.winlator.cmod.winhandler.WinHandler
import com.winlator.cmod.xenvironment.XEnvironment
import com.winlator.cmod.xserver.XServer
import java.util.concurrent.atomic.AtomicBoolean

/** What [SessionHost] reads from the session. Every getter reads the activity's current value at the moment of the call. */
interface SessionHostContext {
    val activity: AppCompatActivity
    val xServer: XServer?
    val xServerView: XServerRendererView?
    val environment: XEnvironment?
    val winHandler: WinHandler?
    val touchpadView: TouchpadView?
    val inputControlsView: InputControlsView?
    val taskManagerSidebar: TaskManagerSidebar?
    val performanceSession: PerformanceSession?
    val playtimeTracker: PlaytimeTracker?
    val exiting: AtomicBoolean
    val paused: Boolean
    val linuxSession: Boolean
    val desktopSession: Boolean
    val cursorLock: Boolean
}

/**
 * The Android lifecycle of the session screen: pause and resume (with their Linux branches and the PiP exceptions), stop,
 * picture-in-picture, window focus and the freeze or thaw of the guest. Moved out of XServerDisplayActivity as it was.
 * The activity keeps the overrides and calls these at the same points relative to its own `super.onX()` calls; a callback
 * that did work on both sides of the super call has two methods here ([beforePause], [afterPause]).
 */
class SessionHost(private val host: SessionHostContext) {

    /** After `super.onResume()`. */
    fun onResume() {
        if (!host.exiting.get()) GameModeSignal.report(host.activity, true)
        if (host.xServerView != null) host.xServerView!!.setDisplayRateActive(!host.exiting.get())
        if (host.performanceSession != null) host.performanceSession!!.resume()

        if (host.environment != null) {
            host.xServerView!!.onResume()
            if (!host.paused) host.environment!!.onResume()   // a game the user paused stays paused
        }
        host.playtimeTracker!!.resume()
        if (!host.activity.isInPictureInPictureMode && !host.linuxSession && !host.paused)
            ProcessHelper.resumeAllWineProcesses()
        restoreLinuxGameFocus()
    }

    /** Before `super.onPause()`. */
    fun beforePause() {
        if (host.xServerView != null) host.xServerView!!.setDisplayRateActive(false)
        if (host.winHandler != null) host.winHandler!!.resetGamepadState()
        GameModeSignal.report(host.activity, false)
        if (host.taskManagerSidebar != null) host.taskManagerSidebar!!.stop()
        if (host.inputControlsView != null) host.inputControlsView!!.cancelNativeInput()
        if (host.touchpadView != null) host.touchpadView!!.cancelNativeTouches()
    }

    /** After `super.onPause()`. */
    fun afterPause() {
        if (!host.activity.isInPictureInPictureMode) {
            if (host.performanceSession != null) host.performanceSession!!.suspend()
            if (host.environment != null) {
                host.environment!!.onPause()
                host.xServerView!!.onPause()
            }

            if (!host.linuxSession) ProcessHelper.pauseAllWineProcesses()
        }

        host.playtimeTracker!!.saveAndStop()
    }

    /** After `super.onStop()`. */
    fun onStop() {
        host.playtimeTracker!!.saveAndStop()
    }

    /** The user's pause freezes the guest (the pause overlay's freeze callback). */
    fun freezeGuest() {
        if (host.linuxSession) { if (host.environment != null) host.environment!!.onPause() }
        else ProcessHelper.pauseAllWineProcesses()
    }

    /** The user's resume thaws the guest (the pause overlay's thaw callback). */
    fun thawGuest() {
        if (host.linuxSession) { if (host.environment != null) host.environment!!.onResume() }
        else ProcessHelper.resumeAllWineProcesses()
    }

    fun enterPipMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val w = host.xServer!!.screenInfo.width.toInt()
        val h = host.xServer!!.screenInfo.height.toInt()
        val builder = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(w, h))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && host.xServerView != null) {
            val loc = IntArray(2)
            host.xServerView!!.getLocationOnScreen(loc)
            val hint = Rect(loc[0], loc[1],
                    loc[0] + host.xServerView!!.width, loc[1] + host.xServerView!!.height)
            builder.setSourceRectHint(hint)
        }
        host.activity.enterPictureInPictureMode(builder.build())
    }

    /** After `super.onPictureInPictureModeChanged(...)`. */
    fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, @Suppress("UNUSED_PARAMETER") newConfig: Configuration) {
        if (host.xServerView == null) return
        host.xServerView!!.setPipMode(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            host.xServerView!!.post {
                if (host.xServerView == null) return@post
                val w = host.xServerView!!.width
                val h = host.xServerView!!.height
                if (w > 0 && h > 0) host.xServerView!!.onSurfaceChanged(w, h)
            }
        }
    }

    /** After `super.onWindowFocusChanged(hasFocus)`. */
    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus && host.inputControlsView != null) host.inputControlsView!!.cancelNativeInput()
        if (!hasFocus && host.touchpadView != null) host.touchpadView!!.cancelNativeTouches()

        if (host.touchpadView != null) {
            if (hasFocus && host.cursorLock) {
                // Captured pointer events (a physical mouse) go to the focused view only; the touchpad starts without focus.
                if (!host.touchpadView!!.hasFocus()) host.touchpadView!!.requestFocus()
                host.touchpadView!!.requestPointerCapture()
            }
            else if (!hasFocus)
                host.touchpadView!!.releasePointerCapture()
        }
        if (hasFocus) restoreLinuxGameFocus()
    }

    private fun restoreLinuxGameFocus() {
        if (!host.linuxSession || host.desktopSession || host.xServer == null) return
        host.xServer!!.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.INPUT_DEVICE).use {
            host.xServer!!.windowManager.restoreGameFocus()
            host.xServer!!.inputDeviceManager.refreshFocusedWindow()
        }
    }
}
