package com.skynetemu.app.session

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.winlator.cmod.R
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.linux.LinuxDesktop
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.xserver.TextCursor
import com.winlator.cmod.xserver.XServer
import java.io.File
import java.io.IOException

/** What [LinuxKeyboard] reads from the session. Values are read when needed. */
interface LinuxKeyboardHost {
    val activity: AppCompatActivity
    val handler: Handler?
    val xServer: XServer?
    val touchpadView: TouchpadView?
    val inputControlsView: InputControlsView?
    val desktopSession: Boolean
    val steamSession: Boolean

    /** The id of the Linux runtime the session runs on (read when the desktop's keyboard file is set up). */
    val linuxRuntimeId: String

    fun linuxSetting(name: String): String
    fun hideInputControls()
    fun showDefaultVirtualGamepad()
}

/**
 * The on-screen keyboard in a Linux session: a button that opens and closes it, and (unless the container turns it
 * off) it opens by itself when a tap lands on a text field. X11 does not tell the server that a field has the focus,
 * but the program shows its text cursor (an I-beam) over one, so that is what is looked for after a tap.
 * Moved out of XServerDisplayActivity.setupLinuxKeyboard as it was.
 */
class LinuxKeyboard(private val host: LinuxKeyboardHost) {

    private fun keyboardShown(): Boolean {
        val insets = ViewCompat.getRootWindowInsets(host.activity.window.decorView)
        return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())
    }

    fun setup(rootView: FrameLayout) {
        val activity = host.activity
        val density = activity.resources.displayMetrics.density
        if (host.desktopSession) {
            // A desktop has its own on-screen keyboard (skynet-osk, run by the session): the Android one stays closed, and a tap on
            // a text field is passed to the keyboard of the desktop through a file in the guest's /tmp, which it watches.
            val show = File(LinuxRuntime.rootDir(activity, host.linuxRuntimeId), "tmp/" + LinuxDesktop.OSK_SHOW_FILE)
            host.touchpadView!!.setFingerUpCallback {
                for (delay in intArrayOf(300, 800, 1500)) {
                    host.handler!!.postDelayed({
                        val under = host.xServer!!.inputDeviceManager.pointWindow
                        val cursor = under?.attributes?.cursor
                        if (TextCursor.isTextCursor(cursor)) {
                            try { show.createNewFile() } catch (ignored: IOException) {}
                        }
                    }, delay.toLong())
                }
            }
            return
        }
        if (host.steamSession) {
            // Steam draws its own keyboard: the corner button shows and hides the on-screen gamepad instead of opening Android's.
            val pad = ImageButton(activity)
            pad.setImageResource(R.drawable.ic_gamepad_toggle)
            val padShape = GradientDrawable()
            padShape.shape = GradientDrawable.OVAL
            padShape.setColor(0xcc202428.toInt())
            pad.background = padShape
            pad.setColorFilter(0xffffffff.toInt())
            pad.alpha = 0.6f
            pad.contentDescription = "Gamepad"
            val padSize = (52 * density).toInt()
            val padMargin = (14 * density).toInt()
            val padParams = FrameLayout.LayoutParams(padSize, padSize, Gravity.BOTTOM or Gravity.END)
            padParams.setMargins(padMargin, padMargin, padMargin, padMargin)
            pad.setOnClickListener {
                val controls = host.inputControlsView!!
                val shown = controls.visibility == View.VISIBLE && controls.profile != null
                if (shown) host.hideInputControls()
                else host.showDefaultVirtualGamepad()
                pad.alpha = if (shown) 0.6f else 1f
            }
            rootView.addView(pad, padParams)
        } else if ("0" != host.linuxSetting(LinuxSession.EXTRA_KEYBOARD_BUTTON)) {
            val button = ImageButton(activity)
            button.setImageResource(android.R.drawable.ic_menu_edit)
            val shape = GradientDrawable()
            shape.shape = GradientDrawable.OVAL
            shape.setColor(0xcc202428.toInt())
            button.background = shape
            button.setColorFilter(0xffffffff.toInt())
            button.alpha = 0.6f
            button.contentDescription = "Keyboard"
            val size = (52 * density).toInt()
            val margin = (14 * density).toInt()
            val params = FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END)
            params.setMargins(margin, margin, margin, margin)
            button.setOnClickListener { AppUtils.showKeyboard(activity) }
            rootView.addView(button, params)
        }
        if ("0" != host.linuxSetting(LinuxSession.EXTRA_AUTO_KEYBOARD)) {
            host.touchpadView!!.setFingerUpCallback {
                // The program changes the cursor when the pointer arrives over a field, and a slow one takes a while: look
                // again a few times after the tap. The keyboard opens when a text cursor is seen. It is never closed from
                // here: a program that does not show one (a web view such as Steam's) would then lose the keyboard it was
                // given with the button at every tap.
                for (delay in intArrayOf(300, 800, 1500)) {
                    host.handler!!.postDelayed({
                        val under = host.xServer!!.inputDeviceManager.pointWindow
                        val cursor = under?.attributes?.cursor
                        if (TextCursor.isTextCursor(cursor) && !keyboardShown()) AppUtils.showKeyboard(activity)
                    }, delay.toLong())
                }
            }
        }
    }
}
