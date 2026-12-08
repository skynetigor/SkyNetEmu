package com.skynetemu.app.session

import android.app.Activity
import android.widget.Button
import android.widget.Switch
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.input.TouchInputModeDialog
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.xserver.XServer
import java.util.function.Consumer

/** What [SidebarMousePresenter] reads and writes in the session. Values are read when needed. */
interface SidebarMouseHost {
    val activity: Activity
    val container: Container?
    val shortcut: Shortcut?
    val linuxSession: Boolean
    val xServer: XServer?
    val touchpadView: TouchpadView?
    val inputControlsView: InputControlsView?

    var touchInputMode: String
    var simulateTouchScreen: Boolean
    var isMouseDisabled: Boolean
    var isRelativeMouseMovement: Boolean

    fun applyCursorVisibility()
}

/**
 * The Mouse panel of the sidebar: the input mode button (touchscreen/native, touchpad, mouse) and the relative-mouse and
 * disable-mouse switches. Moved out of XServerDisplayActivity.wireSidebarListeners as it was; the call stays at the same place.
 */
class SidebarMousePresenter(private val host: SidebarMouseHost) {

    fun setup() {
        val activity = host.activity
        // The labels, modes and the relative switch use the value at wire time, as the old code did (the session flag is set
        // later in onCreate). The click handler must read it when the button is pressed, as the old field read did.
        val linuxSession = host.linuxSession

        val inputMode = activity.findViewById<Button>(R.id.SInputMode)
        if (inputMode != null) {
            val modes = arrayOf(if (linuxSession) "native" else "touchscreen", "touchpad", "mouse")
            val labels = activity.resources.getStringArray(if (linuxSession) R.array.linux_input_modes else R.array.input_modes)
            inputMode.text = labels[listOf(*modes).indexOf(host.touchInputMode)]
            inputMode.setOnClickListener {
                TouchInputModeDialog.show(activity, activity.getString(R.string.input_mode), labels, modes, host.touchInputMode,
                    Consumer { mode ->
                        if (mode == host.touchInputMode) return@Consumer
                        host.touchInputMode = mode
                        inputMode.text = labels[listOf(*modes).indexOf(mode)]
                        host.simulateTouchScreen = "native" == mode || "touchscreen" == mode
                        if (!host.simulateTouchScreen) {
                            host.isMouseDisabled = false
                            val disabled = activity.findViewById<Switch>(R.id.SWDisableMouse)
                            disabled?.isChecked = false
                            host.touchpadView?.setMouseEnabled(true)
                        }
                        host.inputControlsView?.cancelNativeInput()
                        host.touchpadView?.setInputMode(mode, host.linuxSession)
                        host.applyCursorVisibility()
                        val shortcut = host.shortcut
                        if (shortcut != null) {
                            shortcut.putExtra(if (host.linuxSession) "linuxTouchMode" else "touchInputMode", mode)
                            shortcut.putExtra("simTouchScreen", if (host.simulateTouchScreen) "1" else "0")
                            if (!host.simulateTouchScreen) {
                                shortcut.putExtra("disableMouse", "0")
                            }
                            shortcut.saveData()
                        } else {
                            val container = host.container!!
                            container.putExtra(if (host.linuxSession) "linuxTouchMode" else "touchInputMode", mode)
                            container.saveData()
                        }
                    })
            }
        }

        host.applyCursorVisibility()
        val swRelativeMouse = activity.findViewById<Switch>(R.id.SWRelativeMouse)
        if (swRelativeMouse != null) {
            swRelativeMouse.isEnabled = !linuxSession
            swRelativeMouse.isChecked = !linuxSession && host.isRelativeMouseMovement
            swRelativeMouse.setOnCheckedChangeListener { _, checked ->
                host.isRelativeMouseMovement = checked
                host.xServer?.setRelativeMouseMovement(host.isRelativeMouseMovement)
            }
        }

        val swDisableMouse = activity.findViewById<Switch>(R.id.SWDisableMouse)
        if (swDisableMouse != null) {
            swDisableMouse.isChecked = host.isMouseDisabled
            swDisableMouse.setOnCheckedChangeListener { _, checked ->
                host.isMouseDisabled = checked
                host.touchpadView?.setMouseEnabled(!host.isMouseDisabled)
                host.applyCursorVisibility()
            }
        }
    }
}
