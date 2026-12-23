package com.skynetemu.app.session

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.util.Rational
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.preference.PreferenceManager
import com.winlator.cmod.R
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.core.ProcessHelper
import com.winlator.cmod.core.WineRequestHandler
import com.winlator.cmod.core.WinlatorLogcatLogger
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.FramePipelineDiagnostics
import com.winlator.cmod.linux.LinuxLiftedUiOverlay
import com.winlator.cmod.linux.SteamConsoleBridge
import com.winlator.cmod.linux.SteamGameLaunchMonitor
import com.winlator.cmod.lsfg.LsfgManager
import com.winlator.cmod.midi.MidiHandler
import com.winlator.cmod.telemetry.GameSessionRecorder
import com.winlator.cmod.telemetry.LinuxDiagnostics
import com.winlator.cmod.telemetry.Telemetry
import com.winlator.cmod.xserver.extensions.XInput2Extension
import java.util.concurrent.Executors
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
    val preloaderDialog: PreloaderDialog?
    val shortcut: Shortcut?
    val midiHandler: MidiHandler?
    val wineRequestHandler: WineRequestHandler?
    val steamGameLaunchMonitor: SteamGameLaunchMonitor?
    val steamConsoleBridge: SteamConsoleBridge?
    var liftedUi: android.webkit.WebView?
    var winlatorLogcatLogger: WinlatorLogcatLogger?
    /** The static `XServerDisplayActivity.NOTIFICATION_ID`, which is not final: read at the moment of the call. */
    val notificationId: Int

    fun stopWatchingRealMouse()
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

    /** Ends the session: stops the environment and, on a worker thread, waits for the teardown, then restarts the application. */
    /** Set by [relaunch]: the intent the session starts again once it has been torn down (instead of the library). */
    @Volatile private var relaunchIntent: android.content.Intent? = null

    /** Ends the session like [exit], then starts [intent] (the same game again) in a fresh process. */
    fun relaunch(intent: android.content.Intent) {
        relaunchIntent = intent
        exit()
    }

    fun exit() {
        if (!host.exiting.compareAndSet(false, true)) return
        if (host.xServerView != null) host.xServerView!!.setDisplayRateActive(false)
        GameModeSignal.report(host.activity, false)
        FramePipelineDiagnostics.stop()
        if (host.performanceSession != null) host.performanceSession!!.close()
        LinuxDiagnostics.stop()
        GameSessionRecorder.end()
        NotificationManagerCompat.from(host.activity).cancel(host.notificationId)
        val removeLoadingBar = PreferenceManager.getDefaultSharedPreferences(host.activity)
                .getBoolean("remove_loading_bar_when_booting_games", false)
        if (!removeLoadingBar) host.preloaderDialog!!.showOnUiThread(R.string.shutdown)

        if (host.xServerView != null) {
            host.xServerView!!.forceCleanup()
        }

        host.playtimeTracker!!.saveAndStop()

        if (host.midiHandler != null)
            host.midiHandler!!.stop()

        if (host.xServer != null) {
            val xi = host.xServer!!.getExtension<XInput2Extension>(XInput2Extension.MAJOR_OPCODE.toInt())
            if (xi != null) xi.touch.close()
        }
        if (host.environment != null)
            host.environment!!.stopEnvironmentComponents()
        if (host.winHandler != null)
            host.winHandler!!.stop()
        if (host.wineRequestHandler != null)
            host.wineRequestHandler!!.stop()

        Executors.newSingleThreadExecutor().execute {

            try {
                if (host.environment != null) host.environment!!.awaitTeardown()
            } catch (error: IllegalStateException) {
                Log.e("ContainerShutdown", "Container shutdown did not complete", error)
                host.activity.runOnUiThread {
                    host.preloaderDialog!!.closeOnUiThread()
                    host.exiting.set(false)
                    android.app.AlertDialog.Builder(host.activity).setMessage(R.string.container_shutdown_failed)
                            .setPositiveButton(android.R.string.ok, null).show()
                }
                return@execute
            }
            if (host.shortcut != null && GameSaveManager.shouldAutoBackup(host.activity, host.shortcut)) {
                val saveResult = GameSaveManager.backup(host.shortcut, true)
                if (saveResult.ok) {
                    Log.i("GameSaveManager", "Auto backup completed: " + saveResult.fileCount + " files")
                } else {
                    Log.w("GameSaveManager", "Auto backup skipped/failed: " + saveResult.error)
                }
            }

            // The process ends right after this: one bounded attempt to send the session summary.
            if (host.performanceSession != null) host.performanceSession!!.awaitRestore()
            Telemetry.flushNow(1500)
            host.preloaderDialog!!.closeOnUiThread()
            val again = relaunchIntent
            host.activity.runOnUiThread {
                if (again != null) AppUtils.restartInto(host.activity.applicationContext, again)
                else AppUtils.restartApplication(host.activity.applicationContext)
            }
        }
    }

    /** Before `super.onDestroy()`. */
    fun onDestroy() {
        if (host.winHandler != null && !host.exiting.get()) host.winHandler!!.stop()
        if (host.liftedUi != null && host.inputControlsView != null) host.inputControlsView!!.setUiTouchTarget(null)
        if (host.liftedUi != null) {
            LinuxLiftedUiOverlay.detach(host.activity.findViewById<FrameLayout>(R.id.FLXServerDisplay), host.liftedUi)
            host.liftedUi = null
        }
        GameModeSignal.report(host.activity, false)
        if (host.steamGameLaunchMonitor != null) host.steamGameLaunchMonitor!!.stop()
        if (host.steamConsoleBridge != null) host.steamConsoleBridge!!.stop()
        if (!host.activity.isChangingConfigurations && host.environment != null)
            host.environment!!.stopEnvironmentComponents()
        if (host.inputControlsView != null) host.inputControlsView!!.cancelNativeInput()
        if (host.touchpadView != null) host.touchpadView!!.cancelNativeTouches()
        FramePipelineDiagnostics.stop()
        if (host.performanceSession != null) host.performanceSession!!.close()
        host.stopWatchingRealMouse()
        if (host.winlatorLogcatLogger != null) {
            ProcessHelper.removeDebugCallback(host.winlatorLogcatLogger)
            host.winlatorLogcatLogger!!.stop()
            host.winlatorLogcatLogger = null
        }
        if (host.taskManagerSidebar != null) host.taskManagerSidebar!!.stop()
        if (host.xServer != null) {
            val xi = host.xServer!!.getExtension<XInput2Extension>(XInput2Extension.MAJOR_OPCODE.toInt())
            if (xi != null) xi.touch.close()
        }
        LsfgManager.endSession()
    }
}
