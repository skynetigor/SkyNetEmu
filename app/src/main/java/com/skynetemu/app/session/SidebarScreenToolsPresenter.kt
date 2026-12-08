package com.skynetemu.app.session

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import com.winlator.cmod.R
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.Callback
import com.winlator.cmod.math.Mathf
import com.winlator.cmod.widget.MagnifierView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.VulkanXServerView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.xserver.XServer

/** What [SidebarScreenToolsPresenter] reads and calls in the session. Values are read when needed. */
interface SidebarScreenToolsHost {
    val activity: Activity
    val xServer: XServer?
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
    private var magnifierView: MagnifierView? = null
    private var softStretchEnabled = false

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

    fun setupMagnifier() {
        val activity = host.activity
        val btItemMagnifier = activity.findViewById<View>(R.id.BTItemMagnifier)
        if (btItemMagnifier != null) {
            btItemMagnifier.setOnClickListener {
                val xServer = host.xServer
                if (xServer != null && xServer.isDisplayX) {
                    AppUtils.showToast(activity, R.string.magnifier_not_available)
                    host.closeDrawers()
                    return@setOnClickListener
                }
                val renderer = host.xServerView
                if (renderer != null) {
                    if (magnifierView == null) {
                        val flContainer = activity.findViewById<FrameLayout>(R.id.FLXServerDisplay)
                        val magnifier = MagnifierView(activity)
                        magnifierView = magnifier
                        magnifier.zoomButtonCallback = Callback<Float> { value ->
                            renderer.magnifierZoom = Mathf.clamp(renderer.magnifierZoom + value, 1.0f, 3.0f)
                            magnifierView!!.setZoomValue(renderer.magnifierZoom)
                        }
                        magnifier.setZoomValue(renderer.magnifierZoom)
                        magnifier.hideButtonCallback = Runnable {
                            flContainer.removeView(magnifierView)
                            magnifierView = null
                        }
                        flContainer.addView(magnifier)
                    }
                }
                host.closeDrawers()
            }
        }
    }

    fun setupSoftStretch() {
        val btItemSoftStretch = host.activity.findViewById<View>(R.id.BTItemSoftStretch)
        if (btItemSoftStretch != null) {
            btItemSoftStretch.setOnClickListener {
                val rendererRef = host.xServerView
                if (rendererRef != null) {
                    softStretchEnabled = !softStretchEnabled

                    if (softStretchEnabled && !rendererRef.isFullscreen) {
                        rendererRef.toggleFullscreen()
                        host.touchpadView?.toggleFullscreen()
                    }
                    if (rendererRef is VulkanXServerView) {
                        rendererRef.setStretchMode(if (softStretchEnabled) 1 else 0)
                    }
                    btItemSoftStretch.isSelected = softStretchEnabled
                }
                host.closeDrawers()
            }
        }
    }
}
