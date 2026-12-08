package com.skynetemu.app.session

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.winlator.cmod.R

/** What [SidebarQuickActionsPresenter] calls in the session. Everything is done when a button is pressed. */
interface SidebarQuickActionsHost {
    val activity: Activity

    /** Pauses the session, or resumes it when it is paused. */
    fun togglePause()
    fun showKeyboard()
    fun showVibrationDialog()
    fun closeDrawers()
}

/**
 * The small buttons of the sidebar: pause, keyboard and vibration. Moved out of XServerDisplayActivity.wireSidebarListeners
 * as they were; each call stays at the same place.
 */
class SidebarQuickActionsPresenter(private val host: SidebarQuickActionsHost) {

    fun setupPause() {
        val btItemPause = host.activity.findViewById<View>(R.id.BTItemPause) as ViewGroup?
        if (btItemPause != null) {
            btItemPause.setOnClickListener {
                host.togglePause()
                host.closeDrawers()
            }
        }
    }

    fun setupKeyboard() {
        val btSubKeyboard = host.activity.findViewById<View>(R.id.BTSubKeyboard)
        if (btSubKeyboard != null) {
            btSubKeyboard.setOnClickListener {
                host.showKeyboard()
                host.closeDrawers()
            }
        }
    }

    fun setupVibration() {
        val btSubVibration = host.activity.findViewById<View>(R.id.BTSubVibration)
        if (btSubVibration != null) {
            btSubVibration.setOnClickListener {
                host.showVibrationDialog()
                host.closeDrawers()
            }
        }
    }
}
