package com.skynetemu.app.session

import android.app.Activity
import android.content.Context
import android.hardware.input.InputManager
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.winlator.cmod.inputcontrols.ExternalController
import com.winlator.cmod.math.XForm
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.winhandler.MouseEventFlags
import com.winlator.cmod.winhandler.WinHandler
import com.winlator.cmod.xserver.Pointer
import com.winlator.cmod.xserver.XServer

/** What [InputHost] reads from the session. Values are read when needed: the activity sets them during onCreate. */
interface InputHostContext {
    val activity: Activity
    val xServer: XServer?
    val xServerView: XServerRendererView?
    val winHandler: WinHandler?
    val touchpadView: TouchpadView?
    val inputControlsView: InputControlsView?
    val touchInputMode: String
    val isPaused: Boolean
}

/**
 * The activity's input entry points, moved as they were: the captured pointer (a mouse held by the window), the real-mouse
 * watch and the cursor visibility that follows it, and the key and generic-motion dispatch. The activity keeps the
 * overrides (dispatchKeyEvent, dispatchGenericMotionEvent) as one-line calls; the order of the handlers and which
 * events are consumed or passed on to the super class is unchanged.
 */
class InputHost(private val host: InputHostContext) {
    private val xform = XForm.getInstance()
    private var capturedRemainderX = 0f
    private var capturedRemainderY = 0f
    private var realMouseListener: InputManager.InputDeviceListener? = null
    private var realMouseConnected = false

    // Read when a branch needs them, as the old field reads were (an event no branch handles touches neither).
    private val xServer: XServer get() = host.xServer!!
    private val winHandler: WinHandler get() = host.winHandler!!

    fun handleCapturedPointer(event: MotionEvent) {
        when (event.action) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val button = event.actionButton
                if (button == MotionEvent.BUTTON_PRIMARY) {
                    if (xServer.isRelativeMouseMovement) winHandler.mouseEvent(MouseEventFlags.LEFTDOWN, 0, 0, 0)
                    else xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
                } else if (button == MotionEvent.BUTTON_SECONDARY) {
                    if (xServer.isRelativeMouseMovement) winHandler.mouseEvent(MouseEventFlags.RIGHTDOWN, 0, 0, 0)
                    else xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT)
                } else if (button == MotionEvent.BUTTON_TERTIARY) {
                    if (xServer.isRelativeMouseMovement) winHandler.mouseEvent(MouseEventFlags.MIDDLEDOWN, 0, 0, 0)
                    else xServer.injectPointerButtonPress(Pointer.Button.BUTTON_MIDDLE)
                }
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val button = event.actionButton
                if (button == MotionEvent.BUTTON_PRIMARY) {
                    if (xServer.isRelativeMouseMovement) winHandler.mouseEvent(MouseEventFlags.LEFTUP, 0, 0, 0)
                    else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
                } else if (button == MotionEvent.BUTTON_SECONDARY) {
                    if (xServer.isRelativeMouseMovement) winHandler.mouseEvent(MouseEventFlags.RIGHTUP, 0, 0, 0)
                    else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT)
                } else if (button == MotionEvent.BUTTON_TERTIARY) {
                    if (xServer.isRelativeMouseMovement) winHandler.mouseEvent(MouseEventFlags.MIDDLEUP, 0, 0, 0)
                    else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_MIDDLE)
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                // A fast mouse's samples arrive batched, and relative values are not accumulated in a batch: every sample counts.
                var sumX = event.x
                var sumY = event.y
                for (h in event.historySize - 1 downTo 0) {
                    sumX += event.getHistoricalX(h)
                    sumY += event.getHistoricalY(h)
                }
                val p = XForm.transformPoint(xform, sumX + capturedRemainderX, sumY + capturedRemainderY)
                val dx = p[0].toInt()
                val dy = p[1].toInt()
                capturedRemainderX = p[0] - dx
                capturedRemainderY = p[1] - dy
                if (xServer.isRelativeMouseMovement)
                    winHandler.mouseEvent(MouseEventFlags.MOVE, dx, dy, 0)
                else
                    xServer.injectPointerMoveDelta(dx, dy)
            }
            MotionEvent.ACTION_SCROLL -> {
                val scrollY = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (scrollY <= -1.0f) {
                    if (xServer.isRelativeMouseMovement) {
                        winHandler.mouseEvent(MouseEventFlags.WHEEL, 0, 0, scrollY.toInt() * 270)
                    } else {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN)
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_DOWN)
                    }
                } else if (scrollY >= 1.0f) {
                    if (xServer.isRelativeMouseMovement) {
                        winHandler.mouseEvent(MouseEventFlags.WHEEL, 0, 0, scrollY.toInt() * 270)
                    } else {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP)
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_UP)
                    }
                }
            }
        }
    }

    /** The unregister half, called from the activity's onDestroy at the same place as before. */
    fun stopWatchingRealMouse() {
        val listener = realMouseListener
        if (listener != null) {
            val inputManager = host.activity.getSystemService(Context.INPUT_SERVICE) as InputManager?
            inputManager?.unregisterInputDeviceListener(listener)
            realMouseListener = null
        }
    }

    /**
     * Track physical mouse devices. Explicit touchpad mode still accepts fingers; cursor visibility follows the mode.
     */
    fun watchRealMouse() {
        val inputManager = host.activity.getSystemService(Context.INPUT_SERVICE) as InputManager? ?: return
        applyRealMouse()
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) { applyRealMouse() }
            override fun onInputDeviceRemoved(deviceId: Int) { applyRealMouse() }
            override fun onInputDeviceChanged(deviceId: Int) { applyRealMouse() }
        }
        realMouseListener = listener
        inputManager.registerInputDeviceListener(listener, null)
    }

    fun applyRealMouse() {
        var connected = false
        for (id in InputDevice.getDeviceIds()) {
            if (isRealMouse(InputDevice.getDevice(id))) { connected = true; break }
        }
        val realMouse = connected
        host.activity.runOnUiThread {
            realMouseConnected = realMouse
            applyCursorVisibility()
        }
    }

    fun applyCursorVisibility() {
        val activity = host.activity
        if (Looper.myLooper() != activity.mainLooper) {
            activity.runOnUiThread { applyCursorVisibility() }
            return
        }
        if (activity.isDestroyed) return
        val touchpad = "touchpad" == host.touchInputMode
        val touchpadView = host.touchpadView
        if (touchpadView != null) {
            touchpadView.setTouchpadMode(touchpad)
            touchpadView.setRealMouseConnected(realMouseConnected && !touchpad)
        }
        val xServerView = host.xServerView
        if (xServerView != null) {
            // While a game confines the pointer (mouse look) its own cursor decides: the forced arrow would sit over the game.
            val xServer = host.xServer
            val gameHoldsPointer = xServer != null && xServer.grabManager.confineWindow != null
            xServerView.setForceCursor(touchpad || (realMouseConnected && !gameHoldsPointer))
            xServerView.setCursorVisible(touchpad || realMouseConnected)
        }
    }

    /** The activity's dispatchGenericMotionEvent; [superDispatch] is the super class's, called last as before. */
    fun dispatchGenericMotionEvent(event: MotionEvent, superDispatch: (MotionEvent) -> Boolean): Boolean {
        if (host.isPaused) return true
        var handledByWinHandler = false
        var handledByTouchpadView = false

        val winHandler = host.winHandler
        if (winHandler != null) {
            handledByWinHandler = winHandler.onGenericMotionEvent(event)
        }

        val touchpadView = host.touchpadView
        if (touchpadView != null) {
            handledByTouchpadView = touchpadView.onExternalMouseEvent(event)
        }

        val handledBySuper = superDispatch(event)

        return handledByWinHandler || handledByTouchpadView || handledBySuper
    }

    /** The activity's dispatchKeyEvent; [superDispatch] is the super class's, only called where the old expression called it. */
    fun dispatchKeyEvent(event: KeyEvent, pauseOverlay: PauseOverlay, superDispatch: (KeyEvent) -> Boolean): Boolean {
        if (pauseOverlay.isPaused && event.keyCode != KeyEvent.KEYCODE_BACK) {
            val key = event.keyCode
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (key == KeyEvent.KEYCODE_BUTTON_START
                    || key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_SPACE))
                pauseOverlay.setPaused(false)
            return true
        }

        val inputControlsView = host.inputControlsView
        val winHandler = host.winHandler
        val xServer = host.xServer

        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE || event.keyCode == KeyEvent.KEYCODE_HOME
                    || event.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
                @Suppress("UNUSED_VARIABLE")
                val handled = inputControlsView!!.onKeyEvent(event)
                        || (winHandler != null && winHandler.onKeyEvent(event))
                        && (xServer != null && xServer.keyboard.onKeyEvent(event))
                return true
            }
        }

        return (!inputControlsView!!.onKeyEvent(event) && !winHandler!!.onKeyEvent(event)
                && xServer!!.keyboard.onKeyEvent(event)) ||
                (!ExternalController.isGameController(event.device) && superDispatch(event))
    }

    companion object {
        /**
         * A mouse that is a device of its own. While the window holds the pointer captured Android reports a mouse as
         * MOUSE_RELATIVE, and some mice carry a joystick interface too; the phone's own touchpad (sec_touchpad), a
         * keyboard's trackpad, the touch screen and game pads are not mice.
         */
        @JvmStatic
        fun isRealMouse(device: InputDevice?): Boolean {
            if (device == null || device.isVirtual) return false
            val sources = device.sources
            val pointer = (sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                    || (sources and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
            if (!pointer) return false
            return (sources and (InputDevice.SOURCE_TOUCHSCREEN or InputDevice.SOURCE_TOUCHPAD or InputDevice.SOURCE_GAMEPAD)) == 0
        }
    }
}
