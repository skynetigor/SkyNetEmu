package com.skynetemu.app.session

import android.util.Log
import com.winlator.cmod.telemetry.GameSessionRecorder
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.xserver.Property
import com.winlator.cmod.xserver.Window
import com.winlator.cmod.xserver.XServer

/** What the frame-rating tracker reads from the session. Values are read when needed. */
interface FrameRatingHost {
    val xServer: XServer?
    val xServerView: XServerRendererView?
    val linuxSession: Boolean
    val desktopSession: Boolean

    /** True once a window that presents GPU frames (a dma-buf) has been picked as the game window. */
    var directRendererWindow: Boolean

    fun isSessionApplicationWindow(window: Window): Boolean
    fun isInsideSessionApplicationWindow(window: Window): Boolean
    fun runOnUiThread(action: Runnable)
}

/**
 * Picks the window whose frames feed the HUD and the telemetry, from the X server's window events. The code moved
 * unchanged out of the activity's window listener and its changeFrameRatingVisibility / updateFrameRating; the state
 * is in [HudState].
 */
class FrameRatingTracker(private val host: FrameRatingHost, private val hudState: HudState) {

    /**
     * Wine's wrapper tags the window it renders with a _MESA_DRV property, and that is how the HUD finds the
     * window whose frames it counts. A Linux session has no such tag: the first top-level window that draws is it.
     */
    fun selectFrameRatingWindowOfLinuxSession(window: Window, direct: Boolean) {
        if (!host.linuxSession) return
        if (direct && !host.desktopSession) host.xServer!!.windowManager.protectGameWindow(window)
        // A game may present into a child of its top-level window (Shadow of the Tomb Raider does), and the
        // renderer counts frames by the window they are presented to.
        if (!(host.isSessionApplicationWindow(window) || direct && host.isInsideSessionApplicationWindow(window))) return
        // Steam keeps its CPU-drawn windows next to the game, and one of them draws first. A window that
        // presents GPU frames (a dma-buf) is the game: it takes the counting over from a CPU-drawn window,
        // and from another presenting window once it holds the keyboard focus.
        if (direct && window.id != hudState.activeRendererWindowId && (!host.directRendererWindow
                || window === host.xServer!!.windowManager.focusedWindow)) {
            host.directRendererWindow = true
            hudState.activeRendererWindowId = window.id
            host.xServerView?.setSessionWindowId(window.id)
            if (hudState.frameRatingWindowId != -1) {
                hudState.frameRatingWindowId = window.id
                host.xServerView?.setFpsWindowId(window.id)
            }
        }
        // Telemetry must count accepted direct frames even with the HUD hidden.
        if (hudState.activeRendererWindowId == -1) {
            hudState.activeRendererWindowId = window.id
            host.xServerView?.setSessionWindowId(window.id)
        }
        if (hudState.frameRatingWindowId != -1) return
        if (!(hudState.modernHud != null && hudState.modernHud!!.isUserEnabled)) return
        hudState.frameRatingWindowId = window.id
        hudState.activeRendererWindowId = window.id
        host.xServerView?.setFpsWindowId(window.id)
        if (hudState.modernHud != null) host.runOnUiThread { hudState.modernHud!!.onRendererDetected(null) }
    }

    /** The frame part of the activity's onUpdateWindowContent (after the window was selected). */
    fun onWindowContentUpdated(window: Window) {
        if (window.id == hudState.activeRendererWindowId) GameSessionRecorder.onFrame()

        if (hudState.frameRatingWindowId == window.id) {
            hudState.modernHud?.onFrame()
        } else if (hudState.frameRatingWindowId == -1 && (hudState.lastRendererName != null || host.linuxSession)
                && host.isSessionApplicationWindow(window)
                && hudState.modernHud != null && hudState.modernHud!!.isUserEnabled) {
            hudState.frameRatingWindowId = window.id
            hudState.activeRendererWindowId = window.id
            host.xServerView?.setSessionWindowId(window.id)
            host.xServerView?.setFpsWindowId(window.id)
            hudState.modernHud!!.onFrame()
        }
    }

    fun updateFrameRating(window: Window?) {
        if (window == null || hudState.frameRatingWindowId != window.id) return
        hudState.modernHud?.onFrame()
    }

    fun changeFrameRatingVisibility(window: Window, property: Property?) {
        val propName = property?.nameAsString()

        if (property != null) {
            if (hudState.activeRendererWindowId == -1 && propName!!.contains("_MESA_DRV")) {
                hudState.activeRendererWindowId = window.id
                host.xServerView?.setSessionWindowId(window.id)
                GameSessionRecorder.onRenderer()
            }

            if (propName!!.contains("_MESA_DRV_ENGINE_NAME")
                    && (hudState.activeRendererWindowId == -1 || window.id == hudState.activeRendererWindowId)) {
                hudState.lastRendererName = property.toString()
            }
        } else if (hudState.activeRendererWindowId != -1 && window.id == hudState.activeRendererWindowId) {
            hudState.activeRendererWindowId = -1
            hudState.lastRendererName = null
            host.xServerView?.setSessionWindowId(-1)
        }

        if (hudState.modernHud == null) return

        if (property != null) {
            if (hudState.frameRatingWindowId == -1 && propName!!.contains("_MESA_DRV")) {
                hudState.frameRatingWindowId = window.id
                host.xServerView?.setFpsWindowId(window.id)
                Log.d("XServerDisplayActivity", "Showing hud for Window " + window.name)
                if (hudState.modernHud != null) {
                    val nameToPass = hudState.lastRendererName
                    host.runOnUiThread { hudState.modernHud?.onRendererDetected(nameToPass) }
                }
            }

            if (propName!!.contains("_MESA_DRV_ENGINE_NAME") && window.id == hudState.frameRatingWindowId) {
                val rendererName = property.toString()
                if (hudState.modernHud != null) host.runOnUiThread { hudState.modernHud?.setRenderer(rendererName) }
            }
            if (propName.contains("_MESA_DRV_GPU_NAME") && window.id == hudState.frameRatingWindowId) {
                val gpuName = property.toString()
                if (hudState.modernHud != null) host.runOnUiThread { hudState.modernHud?.setGpuName(gpuName) }
            }
        } else if (hudState.frameRatingWindowId != -1 && window.id == hudState.frameRatingWindowId) {
            hudState.frameRatingWindowId = -1
            host.xServerView?.setFpsWindowId(-1)
            Log.d("XServerDisplayActivity", "Hiding hud for Window " + window.name)
            if (hudState.modernHud != null) host.runOnUiThread { hudState.modernHud?.onRendererGone() }
        }
    }
}
