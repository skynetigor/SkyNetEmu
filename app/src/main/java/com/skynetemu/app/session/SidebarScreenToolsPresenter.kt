package com.skynetemu.app.session

import android.app.Activity
import android.view.View
import com.winlator.cmod.R

/** What [SidebarScreenToolsPresenter] reads and calls in the session. Values are read when needed. */
interface SidebarScreenToolsHost {
    val activity: Activity

    fun closeDrawers()
    fun enterPipMode()
}

/**
 * The screen tools of the sidebar: picture-in-picture, fullscreen, magnifier and soft stretch. Moved out of
 * XServerDisplayActivity.wireSidebarListeners as they were; each call stays at the same place.
 */
class SidebarScreenToolsPresenter(private val host: SidebarScreenToolsHost) {

    fun setupPip() {
        val btItemPipMode = host.activity.findViewById<View>(R.id.BTItemPipMode)
        if (btItemPipMode != null) {
            btItemPipMode.setOnClickListener {
                host.enterPipMode()
                host.closeDrawers()
            }
        }
    }
}
