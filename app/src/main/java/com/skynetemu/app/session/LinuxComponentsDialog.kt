package com.skynetemu.app.session

import android.app.Activity
import android.app.AlertDialog
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.LinuxComponents
import com.winlator.cmod.linux.LinuxRuntimeInstaller
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Downloads what a Linux program's settings name and the device does not have, on the screen that was about to start it; the screen then starts again. */
internal object LinuxComponentsDialog {
    /** On the activity's intent, so that it lasts through the restart: the person or a driver that cannot be had said to go on with what is there. */
    private const val EXTRA_CHECKED = "linux_components_checked"

    /** True when nothing is missing. Else the download has begun and the caller stops: the activity is started again when it is done, or closed. */
    fun ready(activity: Activity, container: Container?, shortcut: Shortcut?): Boolean {
        if (container == null || activity.intent.getBooleanExtra(EXTRA_CHECKED, false)) return true
        if (LinuxComponents.missing(activity, container, shortcut).isEmpty()) return true
        download(activity, container, shortcut)
        return false
    }

    private fun download(activity: Activity, container: Container, shortcut: Shortcut?) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val status = TextView(activity).apply { text = "Looking for what is missing…" }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad); addView(status); addView(bar) }
        val left = AtomicBoolean()
        fun close() { left.set(true); LinuxRuntimeInstaller.cancel(); activity.finish() }
        val dialog = AlertDialog.Builder(activity).setTitle("Getting it ready to play").setView(layout)
            .setNegativeButton(android.R.string.cancel) { _, _ -> close() }.setOnCancelListener { close() }.show()
        dialog.setCanceledOnTouchOutside(false)
        Thread({
            val failure = try {
                LinuxComponents.install(activity.applicationContext, container, shortcut) { text, percent ->
                    if (left.get()) LinuxRuntimeInstaller.cancel()
                    activity.runOnUiThread { status.text = "$text ($percent %)"; bar.isIndeterminate = false; bar.progress = percent }
                }
                null
            } catch (e: IOException) {
                e.message ?: "The download did not work."
            }
            activity.runOnUiThread {
                if (left.get() || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                dialog.dismiss()
                if (failure == null) goOn(activity) else failed(activity, container, shortcut, failure)
            }
        }, "linux-components").start()
    }

    private fun goOn(activity: Activity) {
        activity.intent.putExtra(EXTRA_CHECKED, true)
        activity.recreate()
    }

    private fun failed(activity: Activity, container: Container, shortcut: Shortcut?, failure: String) {
        AlertDialog.Builder(activity).setTitle("Not ready to play yet").setMessage(failure)
            .setPositiveButton("Try again") { _, _ -> download(activity, container, shortcut) }
            .setNeutralButton("Start anyway") { _, _ -> goOn(activity) }
            .setNegativeButton("Close") { _, _ -> activity.finish() }
            .setOnCancelListener { activity.finish() }.show()
    }
}
