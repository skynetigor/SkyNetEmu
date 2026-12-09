package com.skynetemu.app.session

import android.content.SharedPreferences
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.winlator.cmod.widget.VulkanXServerView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.xserver.XServer
import com.winlator.cmod.xserver.extensions.RandrExtension

/** What [DisplayRefresh] reads from the session. Every getter reads the activity's current value at the moment of the call. */
interface DisplayRefreshHost {
    val activity: AppCompatActivity
    val xServer: XServer?
    val xServerView: XServerRendererView?
}

/**
 * The refresh rate the session presents at: the rate chosen at startup (the panel's current mode, or the highest one when the
 * high refresh rate preference is on), the list of panel rates the X server's RandR advertises, and the later changes made
 * by the sidebar. Moved out of XServerDisplayActivity as it was; the activity keeps `getRefreshRate` / `setRefreshRate` as
 * one-line delegates because other classes call them.
 */
class DisplayRefresh(private val host: DisplayRefreshHost) {
    /** The rate the session presents at; 60 until [chooseInitialRate] runs in `onCreate`. */
    var refreshRate = 60.0f
        private set

    /** The `onCreate` block that sets the window's preferred rate (when asked) and reads the rate in use. */
    fun chooseInitialRate(preferences: SharedPreferences) {
        val activity = host.activity
        if (preferences.getBoolean("high_refresh_rate_mode", false)) {
            val params = activity.window.attributes
            params.preferredRefreshRate = pickHighestRefreshRate()
            refreshRate = params.preferredRefreshRate
            activity.window.attributes = params
        } else {
            val display = activity.windowManager.defaultDisplay
            // getRefreshRate() can report the window's 60 Hz preference while the panel
            // is still at 120. The present slot has to follow the mode actually scanning out.
            refreshRate = display.mode.refreshRate
            if (refreshRate < 30f) refreshRate = display.refreshRate
        }
    }

    /** Called by the sidebar (through the activity); the Vulkan renderer follows the new rate. */
    fun setRefreshRate(refreshRate: Float) {
        this.refreshRate = refreshRate
        val view = host.xServerView
        if (view is VulkanXServerView) view.setDisplayRefreshHz(Math.round(refreshRate))
    }

    fun advertisePanelRefreshRates() {
        val randr = host.xServer!!.getExtension<RandrExtension>(RandrExtension.MAJOR_OPCODE.toInt()) ?: return

        val display = host.activity.windowManager.defaultDisplay
        val modes = display.supportedModes
        if (modes == null || modes.isEmpty()) return

        val distinct = java.util.TreeSet<Short>(java.util.Collections.reverseOrder())
        for (mode in modes) {
            val hz = Math.round(mode.refreshRate).toShort()
            if (hz > 0) distinct.add(hz)
        }
        if (distinct.isEmpty()) return

        val rates = ShortArray(distinct.size)
        var index = 0
        for (hz in distinct) rates[index++] = hz

        val activeRate = Math.round(display.refreshRate).toShort()
        randr.setRefreshRates(rates, activeRate)
        Log.d("XServerDisplayActivity", "RandR advertising refresh rates "
                + rates.contentToString() + ", active=" + activeRate)
    }

    private fun pickHighestRefreshRate(): Float {
        val display = host.activity.windowManager.defaultDisplay
        val modes = display.supportedModes

        var maxRefresh = 0f

        for (mode in modes) {
            if (mode.refreshRate > maxRefresh) maxRefresh = mode.refreshRate
        }

        Log.d("XServerDisplayActivity", "Picking refresh rate $maxRefresh")

        return maxRefresh
    }
}
