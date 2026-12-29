package com.skynetemu.app.session

import android.content.SharedPreferences
import android.os.Handler
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.skynetemu.app.display.DisplayScaling
import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.features.HudFeature
import com.skynetemu.app.features.HudInputFeatures
import com.skynetemu.app.features.OverlayGamepadInput
import com.skynetemu.app.platform.AppPlatforms
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.linux.FramePipelineDiagnostics
import com.winlator.cmod.widget.FramePipelineOverlay
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.VulkanXServerView
import com.winlator.cmod.widget.WinlatorHUD
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.xserver.XServer
import com.winlator.cmod.xserver.extensions.DRI3Extension

/**
 * What [UiSetup] reads from the session and the few fields it assigns. Every getter reads the activity's current value at the
 * moment of the call (nothing is copied at wire time); the setters assign the activity's field at once, because the code that
 * follows (and the listeners it registers) read that field through the host.
 */
interface UiSetupHost {
    val activity: AppCompatActivity
    val xServer: XServer?
    val container: Container?
    val shortcut: Shortcut?
    val preferences: SharedPreferences?
    val gameProfile: GameProfiles.Effective?
    val linuxSession: Boolean
    val steamClientSession: Boolean
    val cursorLock: Boolean
    val isMouseDisabled: Boolean
    val simulateTouchScreen: Boolean
    val touchInputMode: String
    val paused: Boolean
    val timeoutHandler: Handler
    val hideControlsRunnable: Runnable?
    val drawerLayout: DrawerLayout?
    val inputControlsManager: InputControlsManager?
    var xServerView: XServerRendererView?
    var touchpadView: TouchpadView?
    var inputControlsView: InputControlsView?
    var globalCursorSpeed: Float
    var gameWindowZoomConfigured: Boolean

    fun isDisplayXEnabled(): Boolean
    fun isLinuxNativeOutput(): Boolean
    fun useEglRenderer(): Boolean
    fun sessionSetting(name: String): String
    fun applyCursorVisibility()
}

/**
 * Builds the session's views: the renderer, the touchpad, the on-screen controls, the HUD, the window stretch and zoom, the
 * touch mode and the keyboard (the body of the old `setupUI`). The order of the statements is the old order, because the
 * listeners and presenters it wires read the fields it assigns along the way. Runs on the UI thread, called by the activity's
 * startup runnable exactly where `setupUI()` was called.
 */
class UiSetup(
    private val host: UiSetupHost,
    private val rendererChoice: RendererChoice,
    private val displayRefresh: DisplayRefresh,
    private val hudState: HudState,
    private val inputHost: InputHost,
    private val linuxKeyboard: LinuxKeyboard,
    private val inputPresenter: SidebarInputPresenter,
    private val hudPresenter: SidebarHudPresenter,
    private val graphicsPresenter: SidebarGraphicsPresenter,
    private val performancePresenter: SidebarPerformancePresenter,
) {
    fun setup() {
        val activity = host.activity
        val rootView = activity.findViewById<FrameLayout>(R.id.FLXServerDisplay)

        val useDisplayX = host.isDisplayXEnabled()

        // The Vulkan renderer loads a bionic driver prepared for Wine containers, so Linux sessions use EGL.
        // "Native" Vulkan output hands frames over as dma-bufs, which only the Vulkan renderer can import.
        val linuxNativeOutput = host.isLinuxNativeOutput()
        val useEGL = host.useEglRenderer()
        // The DRI3 decision can run before a failed probe is replaced by the real renderer name.
        if (host.linuxSession && !linuxNativeOutput) host.xServer!!.extensions.remove(DRI3Extension.MAJOR_OPCODE.toInt())

        host.xServerView = DisplayServers.forSession(host.linuxSession)
            .createRenderer(activity, host.xServer!!, useDisplayX || useEGL)
        val createdView = host.xServerView
        if (createdView is VulkanXServerView) {
            createdView.setDisplayRefreshHz(Math.round(displayRefresh.refreshRate))
        }
        val renderer = host.xServerView!!
        renderer.setCursorVisible(false)

        if (renderer is VulkanXServerView) {
            rendererChoice.configureVulkanRenderer(renderer, linuxNativeOutput)
        }

        if (host.shortcut != null && !host.linuxSession) {
            renderer.setUnviewableWMClasses("explorer.exe")
        }

        rootView.addView(host.xServerView)

        host.globalCursorSpeed = host.preferences!!.getFloat("cursor_speed", 1.0f)
        val touchpadView = TouchpadView(activity, host.xServer!!, host.timeoutHandler, host.hideControlsRunnable)
        host.touchpadView = touchpadView
        touchpadView.setSensitivity(host.globalCursorSpeed)
        touchpadView.setMouseEnabled(!host.isMouseDisabled)
        inputHost.watchRealMouse()
        host.xServer!!.grabManager.onConfineChanged = Runnable { host.applyCursorVisibility() }
        touchpadView.setFourFingersTapCallback {
            if (host.steamClientSession) return@setFourFingersTapCallback
            if (!host.drawerLayout!!.isDrawerOpen(GravityCompat.START))
                host.drawerLayout!!.openDrawer(GravityCompat.START)
        }
        val capturedPointerListener = View.OnCapturedPointerListener { _: View, event: MotionEvent ->
            if (host.paused) return@OnCapturedPointerListener true
            inputHost.handleCapturedPointer(event)
            true
        }
        touchpadView.setOnCapturedPointerListener(if (host.cursorLock) capturedPointerListener else null)
        touchpadView.isFocusable = true
        touchpadView.isFocusableInTouchMode = true
        rootView.addView(touchpadView)

        val inputControlsView = InputControlsView(activity, host.timeoutHandler, host.hideControlsRunnable)
        host.inputControlsView = inputControlsView
        inputControlsView
            .setOverlayOpacity(host.preferences!!.getFloat(OverlayGamepadInput.PREF_OPACITY, InputControlsView.DEFAULT_OVERLAY_OPACITY))
        inputControlsView.setTouchpadView(touchpadView)
        inputControlsView.setXServer(host.xServer!!)
        inputControlsView.visibility = View.GONE
        rootView.addView(inputControlsView)

        val isTimeoutEnabled = host.preferences!!.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)
        if (isTimeoutEnabled) {
            inputPresenter.startTouchscreenTimeout()
        }

        val container = host.container
        if (container != null) {
            val hudModeExtra = host.sessionSetting(HudFeature.EXTRA_MODE)
            val hudOn = HudInputFeatures.hudOffered(host.linuxSession)
                    && HudInputFeatures.hudEnabled(hudModeExtra, container.isShowFPS)

            if (hudOn) {
                // Any stored on-mode, including the removed classic and strip styles, uses the one Modern HUD.
                hudState.modernHud = WinlatorHUD(activity)
                hudState.modernHud!!.visibility = View.GONE
                rootView.addView(hudState.modernHud)
                hudState.modernHud!!.enableByUser()
                renderer.setFrameRating(hudState.modernHud)
            }
        }

        val shortcut = host.shortcut
        var shortcutFullscreenStretched: String? = if (shortcut != null) shortcut.getExtra("fullscreenStretched") else null
        // getExtra gives "" for a value that is not there, never null: a shortcut that says nothing follows its profile (a Linux one) and
        // then its container's scaling, on both platforms.
        if (shortcut != null && shortcutFullscreenStretched!!.isEmpty()) {
            shortcutFullscreenStretched = if (host.linuxSession) GameProfiles.extra(shortcut, host.gameProfile, "fullscreenStretched") else ""
            if (shortcutFullscreenStretched.isEmpty()) shortcutFullscreenStretched = null
        }

        // The Steam container is always native size, so the window of nearly every game is smaller than its screen: it is scaled to the
        // screen unless the container says otherwise ("scaleGameWindow" = 0). A container made before this was a default has no value.
        val steamWindowDefault = host.linuxSession && container != null && AppPlatforms.steam().containers().isManaged(container)
                && container.getExtra("scaleGameWindow").isEmpty()
        // How the picture is fitted to the display, for both platforms (the rules and their table tests are in DisplayScaling).
        val scaling = DisplayScaling.plan(
            linux = host.linuxSession,
            shortcutValue = if (shortcut != null) shortcutFullscreenStretched else null,
            hasContainer = container != null,
            containerStretched = container != null && container.isFullscreenStretched,
            containerScaleWindow = container?.getExtra("scaleGameWindow") ?: "",
            steamDefault = steamWindowDefault,
        )

        host.gameWindowZoomConfigured = scaling.zoomGameWindow
        renderer.setOnGameZoomChanged {
            val view = host.touchpadView!!
            view.post { view.onScreenResized() }
        }
        if (scaling.zoomGameWindow) renderer.setGameWindowZoom(true)

        // Linux "Fit to screen" uses the renderer's aspect-preserving default; only the legacy Windows stretch-to-fill toggles the transform.
        if (scaling.stretchToFill) {
            renderer.toggleFullscreen()
            touchpadView.toggleFullscreen()
        }

        if (shortcut != null) {
            val controlsProfile = shortcut.getExtra("controlsProfile")
            if (!controlsProfile.isEmpty()) {
                val profile = host.inputControlsManager!!.getProfile(Integer.parseInt(controlsProfile))
                if (profile != null)
                    inputPresenter.showInputControls(profile)
            }

            touchpadView.setInputMode(host.touchInputMode, host.linuxSession)
            if (host.simulateTouchScreen) {
                renderer.setCursorVisible(false)
            }
        }
        else if (host.linuxSession && host.simulateTouchScreen) {
            // A container started without a shortcut (its desktop).
            touchpadView.setLinuxTouchMode(true)
            renderer.setCursorVisible(false)
        }
        if (host.linuxSession) {
            touchpadView.setInputMode(host.touchInputMode, true)
            inputHost.applyRealMouse()
            linuxKeyboard.setup(rootView)
        }
        touchpadView.setInputMode(host.touchInputMode, host.linuxSession)
        host.xServer!!.addOnScreenResizeListener { _, _ -> activity.runOnUiThread { host.touchpadView!!.onScreenResized() } }

        AppUtils.observeSoftKeyboardVisibility(host.drawerLayout, renderer::setScreenOffsetYRelativeToCursor)

        hudPresenter.setup()
        graphicsPresenter.setup()
        performancePresenter.setup()
        if (FramePipelineDiagnostics.enabled()) {
            val probeLayout = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            probeLayout.topMargin = Math.round(32 * activity.resources.displayMetrics.density)
            rootView.addView(FramePipelineOverlay(activity), probeLayout)
        }
    }
}
