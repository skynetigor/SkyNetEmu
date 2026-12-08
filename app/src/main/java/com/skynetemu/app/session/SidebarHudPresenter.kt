package com.skynetemu.app.session

import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import com.skynetemu.app.features.HudFeature
import com.skynetemu.app.features.HudInputFeatures
import com.winlator.cmod.R
import com.winlator.cmod.widget.SeekBar
import com.winlator.cmod.widget.WinlatorHUD
import com.winlator.cmod.widget.XServerView

/**
 * The HUD controls of the sidebar (master switch, element checkboxes, scale, opacity, reset) and the HUD's lazy creation.
 * Moved out of XServerDisplayActivity as it was; the HUD view and the frame-rating window ids live in [HudState] because the
 * X server's window listeners use them too.
 */
class SidebarHudPresenter(private val host: SidebarHost, private val hudState: HudState) {

    private val activity get() = host.activity

    fun setup() {
        val swHudMaster = activity.findViewById<Switch?>(R.id.SWHudMaster)
        val llModernOptions = activity.findViewById<LinearLayout?>(R.id.LLModernHudOptions)
        val cbFps = activity.findViewById<CheckBox?>(R.id.CBHudFps)
        val cbGpu = activity.findViewById<CheckBox?>(R.id.CBHudGpu)
        val cbCpuRam = activity.findViewById<CheckBox?>(R.id.CBHudCpuRam)
        val cbRam = activity.findViewById<CheckBox?>(R.id.CBHudRam)
        val cbBattTemp = activity.findViewById<CheckBox?>(R.id.CBHudBattTemp)
        val cbGraph = activity.findViewById<CheckBox?>(R.id.CBHudGraph)
        val cbRenderer = activity.findViewById<CheckBox?>(R.id.CBHudRenderer)
        val sbScale = activity.findViewById<SeekBar?>(R.id.SBHudScale)
        val sbAlpha = activity.findViewById<SeekBar?>(R.id.SBHudAlpha)
        val btResetHud = activity.findViewById<View?>(R.id.BTResetHud)

        var currentMode = 0
        val container = host.container
        if (hudState.modernHud != null) currentMode = 2
        else if (container != null) {
            val extra = host.sessionSetting(HudFeature.EXTRA_MODE)
            currentMode = HudInputFeatures.hudMode(extra, container.isShowFPS)
        }

        val hudOn = currentMode != 0

        llModernOptions?.visibility = if (hudOn) View.VISIBLE else View.GONE

        if (hudState.modernHud != null) {
            syncSidebarUi(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbGraph, cbRenderer, sbScale, sbAlpha)
            bindCheckboxes(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbRenderer)
        }
        sbScale?.setOnValueChangeListener { _, v, isFinal ->
            hudState.modernHud?.setHudScale(1f + (v - 50f) / 50f, isFinal)
        }
        sbAlpha?.setOnValueChangeListener { _, v, isFinal ->
            hudState.modernHud?.setHudAlpha(v / 100f, isFinal)
        }
        btResetHud?.setOnClickListener {
            if (swHudMaster != null && swHudMaster.isChecked) {
                val hud = hudState.modernHud
                if (hud != null) {
                    hud.forceReset()
                    syncSidebarUi(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbGraph, cbRenderer, sbScale, sbAlpha)
                }
            }
        }

        if (swHudMaster != null) {
            swHudMaster.isChecked = hudOn
            swHudMaster.setOnCheckedChangeListener { _, checked ->
                if (checked) {
                    enableLazily()
                    llModernOptions?.visibility = View.VISIBLE
                    if (hudState.modernHud != null) {
                        syncSidebarUi(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbGraph, cbRenderer, sbScale, sbAlpha)
                        bindCheckboxes(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbRenderer)
                    }
                    saveModeToContainer(2)
                } else {
                    hudState.modernHud?.disableByUser()
                    llModernOptions?.visibility = View.GONE
                    saveModeToContainer(0)
                }
            }
        }
    }

    private fun syncSidebarUi(
        cbFps: CheckBox?, cbGpu: CheckBox?, cbCpuRam: CheckBox?, cbRam: CheckBox?, cbBattTemp: CheckBox?,
        cbGraph: CheckBox?, cbRenderer: CheckBox?, sbScale: SeekBar?, sbAlpha: SeekBar?,
    ) {
        val hud = hudState.modernHud ?: return
        hud.syncCheckboxes(cbFps, cbGpu, cbCpuRam, cbBattTemp, cbGraph, cbRenderer, cbRam)
        sbScale?.value = (hud.hudScale - 1f) * 50f + 50f
        sbAlpha?.value = hud.hudAlpha * 100f
    }

    private fun enableLazily() {
        val rootView = activity.findViewById<FrameLayout?>(R.id.FLXServerDisplay)
        val renderer = host.xServerView
        if (rootView == null || renderer == null) return

        val rendererAlreadyActive = hudState.activeRendererWindowId != -1

        if (hudState.modernHud == null) {
            val hud = WinlatorHUD(activity)
            hudState.modernHud = hud
            hud.visibility = View.GONE
            rootView.addView(hud)
            renderer.setFrameRating(hud)
            if (rendererAlreadyActive) {
                hudState.frameRatingWindowId = hudState.activeRendererWindowId
                renderer.setFpsWindowId(hudState.frameRatingWindowId)

                val name = hudState.lastRendererName
                hud.onRendererDetected(name)
            }
        }
        hudState.modernHud!!.enableByUser()
    }

    private fun bindCheckboxes(
        cbFps: CheckBox?, cbGpu: CheckBox?, cbCpuRam: CheckBox?, cbRam: CheckBox?, cbBattTemp: CheckBox?, cbRenderer: CheckBox?,
    ) {
        val hud = hudState.modernHud ?: return
        cbFps?.setOnCheckedChangeListener { _, v -> hud.toggleElement(0, v) }
        cbGpu?.setOnCheckedChangeListener { _, v -> hud.toggleElement(2, v) }
        cbCpuRam?.setOnCheckedChangeListener { _, v -> hud.toggleElement(3, v) }
        cbRam?.setOnCheckedChangeListener { _, v -> hud.toggleElement(7, v) }
        cbBattTemp?.setOnCheckedChangeListener { _, v -> hud.toggleElement(4, v) }
        cbRenderer?.setOnCheckedChangeListener { _, v -> hud.toggleElement(6, v) }
    }

    private fun saveModeToContainer(mode: Int) {
        val container = host.container ?: return
        val shortcut = host.shortcut
        if (host.linuxSession && shortcut != null) {
            shortcut.putExtra(HudFeature.EXTRA_MODE, mode.toString())
            shortcut.saveData()
        } else {
            container.putExtra(HudFeature.EXTRA_MODE, mode.toString())
            container.isShowFPS = mode != 0
            container.saveData()
        }
        val view = host.xServerView
        if (view is XServerView) view.setShowFPS(mode != 0)
    }
}
