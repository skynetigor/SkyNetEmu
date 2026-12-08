package com.skynetemu.app.session

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.winlator.cmod.R
import java.util.function.BooleanSupplier

/**
 * The "program stopped" dialog of a game session and the texts that explain why a program ended.
 *
 * [isSessionOver] tells when the session is already closing (nothing is shown then), [closePreloader] hides the
 * loading screen and [onExit] closes the session; the dialog shows at most once.
 */
class ProgramExitDialog(
    private val activity: Activity,
    private val isSessionOver: BooleanSupplier,
    private val closePreloader: Runnable,
    private val onExit: Runnable,
) {
    private var shown = false

    fun show(message: String) {
        if (shown || isSessionOver.asBoolean || activity.isFinishing || activity.isDestroyed) return
        shown = true
        closePreloader.run()
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.program_stopped)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> onExit.run() }
            .setNeutralButton(R.string.copy_error, null)
            .setOnCancelListener { onExit.run() }
            .create()
        dialog.setOnShowListener {
            val text = dialog.findViewById<TextView>(android.R.id.message)
            if (text != null) {
                text.setTextIsSelectable(true)
                // Selectable text otherwise takes initial focus and can scroll straight to the last
                // diagnostic. Start at the exit explanation; long-press selection still works.
                var parent = text.parent
                while (parent is View) {
                    if (parent is ScrollView) {
                        val scroll: ScrollView = parent
                        scroll.isFocusableInTouchMode = true
                        scroll.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                        scroll.requestFocus()
                        scroll.post { scroll.scrollTo(0, 0) }
                        break
                    }
                    parent = parent.parent
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
                clipboard?.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.program_stopped), message))
            }
        }
        dialog.show()
    }

    companion object {
        /** Why a Linux program ended with [status] (above 128 is a signal), with the probe and output tails when present. */
        @JvmStatic
        fun linuxExitMessage(status: Int, secondsRunning: Long, venusProbe: String, lastOutput: String): String {
            val reason = if (status > 128) {
                "was stopped by signal " + (status - 128) + (if (status == 139) " (a crash)" else "")
            } else {
                "exited with code $status"
            }
            return "The program $reason after $secondsRunning s." +
                (if (venusProbe.isEmpty()) "" else "\n\n$venusProbe") +
                (if (lastOutput.isEmpty()) "" else "\n\n$lastOutput")
        }

        /** What the Steam version download's screen says when its Steam client ended with [status]. */
        @JvmStatic
        fun steamEndedDuringDownloadMessage(status: Int): String =
            if (status == 0) {
                "Steam was closed before the download finished."
            } else {
                "Steam stopped (" + (if (status > 128) "signal " + (status - 128) else "code $status") +
                    "). Start the download again."
            }
    }
}
