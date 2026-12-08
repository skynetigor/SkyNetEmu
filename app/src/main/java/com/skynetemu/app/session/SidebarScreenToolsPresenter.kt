package com.skynetemu.app.session

import android.app.Activity
import android.view.View
import com.winlator.cmod.R
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.XServerRendererView

/** What [SidebarScreenToolsPresenter] reads and calls in the session. Values are read when needed. */
interface SidebarScreenToolsHost {
    val activity: Activity
    val xServerView: XServerRendererView?
    val touchpadView: TouchpadView?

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

    fun setupFullscreen() {
        val btItemToggleFullscreen = host.activity.findViewById<View>(R.id.BTItemToggleFullscreen)
        if (btItemToggleFullscreen != null) {
            btItemToggleFullscreen.setOnClickListener {
                val xServerView = host.xServerView
                if (xServerView != null) {
                    xServerView.toggleFullscreen()
                    host.touchpadView?.toggleFullscreen()
                }
                host.closeDrawers()
            }
        }
    }
}
