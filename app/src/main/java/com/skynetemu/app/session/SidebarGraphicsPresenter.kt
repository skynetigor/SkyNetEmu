package com.skynetemu.app.session

import android.view.View
import android.widget.AdapterView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.skynetemu.app.features.FrameGenerationFeatures
import com.skynetemu.app.features.UpscalerFeatures
import com.skynetemu.core.api.features.UpscalerPlugin
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxUpscale
import com.winlator.cmod.lsfg.LsfgManager
import com.winlator.cmod.ui.settings.PerformanceTuningDialog
import com.winlator.cmod.widget.SeekBar
import com.winlator.cmod.widget.VulkanXServerView
import com.winlator.cmod.widget.XServerView
import java.util.Locale

/**
 * The graphics controls of the sidebar: FPS limit, the upscaler (compositor filters and the in-game SGSR 2), sharpness,
 * post effects, the preset button and the live frame generation controls. Moved out of XServerDisplayActivity as it was.
 * [sgsr2Fallback] (SGSR 2 is offered but the game's lighting is basic: the compositor's FSR-style upscaling stands in) is only
 * used here, so it lives here.
 */
class SidebarGraphicsPresenter(private val host: SidebarHost) {

    private val activity get() = host.activity
    private val container: Container? get() = host.container
    private val shortcut: Shortcut? get() = host.shortcut
    private val linuxSession: Boolean get() = host.linuxSession
    private val gameProfile: GameProfiles.Effective? get() = host.gameProfile

    private var sgsr2Fallback = false

    /** The renderer's own filter mode for a sidebar upscaler mode: the in-game temporal upscaler leaves the compositor's scaling off. */
    private fun compositorFilterMode(mode: Int): Int {
        // With basic lighting the in-game upscaler has no velocity buffer: the compositor's FSR-style filter stands in for it on this launch.
        return UpscalerFeatures.compositorFilterMode(mode, sgsr2Fallback)
    }

    /** The persisted integer of the upscaler spinner's item at [position] (declared by the upscaler plugins). */
    private fun upscalerMode(position: Int): Int = UpscalerFeatures.filterModeAtPosition(position)

    /** A spinner of the in-game upscaler: shows [labels], stores the matching [values] entry under [key] when the user picks one. */
    private fun bindUpscaleSpinner(
        spinner: Spinner?, labels: Array<String>, values: Array<String>, key: String, fallback: String,
        shortcut: Shortcut?, container: Container?, changed: Runnable?,
    ) {
        if (spinner == null) return
        val adapter = SidebarSpinners.adapter(activity, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
        val saved = LinuxUpscale.extra(shortcut, container, key, fallback)
        var at = 0
        for (i in values.indices) if (values[i].equals(saved, ignoreCase = true)) at = i
        spinner.setSelection(at, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos < 0 || pos >= values.size) return
                val now = LinuxUpscale.extra(shortcut, container, key, fallback)
                if (values[pos].equals(now, ignoreCase = true)) return
                SessionSettings.saveUpscaleExtra(shortcut, container, key, values[pos])
                changed?.run()
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    fun setup() {
        activity.findViewById<View>(R.id.BTPerformanceTuning).setOnClickListener {
            PerformanceTuningDialog.show(activity, shortcut, host.performanceSession)
        }
        val renderer = host.xServerView
        val isVulkanRenderer = renderer is VulkanXServerView

        val reshadePanel = activity.findViewById<View?>(R.id.LLSubReshade)
        val postFxDivider = activity.findViewById<View?>(R.id.VPostFXDivider)
        val postFxOptions = activity.findViewById<View?>(R.id.LLPostFXOptions)

        if (reshadePanel != null) {
            reshadePanel.visibility = if (isVulkanRenderer) View.VISIBLE else View.GONE
        }
        if (postFxDivider != null) {
            postFxDivider.visibility = if (isVulkanRenderer) View.VISIBLE else View.GONE
        }
        if (postFxOptions != null) {
            postFxOptions.visibility = if (isVulkanRenderer) View.VISIBLE else View.GONE
        }

        val vkRenderer = renderer as? VulkanXServerView
        val nativeRenderer = renderer as? XServerView

        val spNativeFPS = activity.findViewById<Spinner?>(R.id.SPNativeFPS)
        val llStandardOptions = activity.findViewById<View?>(R.id.LLStandardOptions)
        val swEnableFSR = activity.findViewById<Switch?>(R.id.SWEnableFSR)
        val spUpscalerMode = activity.findViewById<Spinner?>(R.id.SPUpscalerMode)
        val lblSharpnessHeader = activity.findViewById<View?>(R.id.LBLSharpnessHeader)
        val sbSharpness = activity.findViewById<SeekBar?>(R.id.SBSharpness)
        val spPostFXMode = activity.findViewById<Spinner?>(R.id.SPPostFXMode)
        val spColorMode = activity.findViewById<Spinner?>(R.id.SPColorMode)
        val btSaveGraphicsPreset = activity.findViewById<View?>(R.id.BTSaveGraphicsPreset)
        val llFrameGenOptions = activity.findViewById<View?>(R.id.LLFrameGenOptions)
        val spFrameGenFPS = activity.findViewById<Spinner?>(R.id.SPFrameGenFPS)
        val sbFrameGenFlow = activity.findViewById<SeekBar?>(R.id.SBFrameGenFlow)
        val tvFrameGenHint = activity.findViewById<View?>(R.id.TVFrameGenHint)
        val lblFrameGenFlow = activity.findViewById<View?>(R.id.LBLFrameGenFlow)
        val spFrameGenEngine = activity.findViewById<Spinner?>(R.id.SPFrameGenEngine)
        val lblFrameGenEngine = activity.findViewById<View?>(R.id.LBLFrameGenEngine)

        llFrameGenOptions?.visibility = View.GONE
        spFrameGenFPS?.visibility = View.GONE
        spColorMode?.visibility = View.GONE
        llStandardOptions?.visibility = if (isVulkanRenderer) View.VISIBLE else View.GONE
        btSaveGraphicsPreset?.visibility = if (isVulkanRenderer) View.VISIBLE else View.GONE
        if (nativeRenderer != null) {
            swEnableFSR?.visibility = View.GONE
            spUpscalerMode?.visibility = View.GONE
            lblSharpnessHeader?.visibility = View.GONE
            sbSharpness?.visibility = View.GONE
            spPostFXMode?.visibility = View.GONE
        }

        val fpsValues = intArrayOf(0, 30, 60, 90, 120)
        val fpsLabels = arrayOf("Off", "30 FPS", "60 FPS", "90 FPS", "120 FPS")

        if (spNativeFPS != null) {
            val a = SidebarSpinners.adapter(activity, fpsLabels)
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spNativeFPS.adapter = a
            val savedFps = if (container != null) host.sessionSetting("graphicsFpsPreset") else ""
            var savedFpsPos = if (savedFps.isEmpty()) 0 else savedFps.toInt()
            if (savedFpsPos < 0 || savedFpsPos >= fpsLabels.size) savedFpsPos = 0
            spNativeFPS.setSelection(savedFpsPos)
            val initialFpsLimit = if (savedFpsPos < fpsValues.size) fpsValues[savedFpsPos] else 0
            vkRenderer?.setFpsLimit(initialFpsLimit)
            nativeRenderer?.setFpsLimit(initialFpsLimit)
            spNativeFPS.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    llStandardOptions?.visibility = if (isVulkanRenderer) View.VISIBLE else View.GONE
                    val fpsLimit = if (pos < fpsValues.size) fpsValues[pos] else 0
                    vkRenderer?.setFpsLimit(fpsLimit)
                    nativeRenderer?.setFpsLimit(fpsLimit)
                    val container = container
                    val shortcut = shortcut
                    if (!isVulkanRenderer && container != null) {
                        if (linuxSession && shortcut != null) {
                            shortcut.putExtra("graphicsFpsPreset", pos.toString())
                            shortcut.saveData()
                        } else {
                            container.putExtra("graphicsFpsPreset", pos.toString())
                            container.saveData()
                        }
                    }
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        if (btSaveGraphicsPreset != null) {
            btSaveGraphicsPreset.setOnClickListener {
                val container = container ?: return@setOnClickListener
                val shortcut = shortcut
                if (linuxSession && shortcut != null) {
                    shortcut.putExtra("graphicsFpsPreset", (spNativeFPS?.selectedItemPosition ?: 0).toString())
                    if (vkRenderer != null) {
                        shortcut.putExtra("graphicsFilterMode",
                            (if (swEnableFSR != null && swEnableFSR.isChecked)
                                (if (spUpscalerMode != null) upscalerMode(spUpscalerMode.selectedItemPosition) else 2) else 0).toString())
                        shortcut.putExtra("graphicsSharpness", (sbSharpness?.value ?: 50f).toString())
                        shortcut.putExtra("graphicsPostFXMode", (spPostFXMode?.selectedItemPosition ?: 0).toString())
                        shortcut.putExtra("graphicsColorMode", "0")
                    }
                    shortcut.saveData()
                } else {
                    container.putExtra("graphicsFpsPreset", (spNativeFPS?.selectedItemPosition ?: 0).toString())
                    if (vkRenderer != null) {
                        container.putExtra("graphicsFilterMode",
                            (if (swEnableFSR != null && swEnableFSR.isChecked)
                                (if (spUpscalerMode != null) upscalerMode(spUpscalerMode.selectedItemPosition) else 2) else 0).toString())
                        container.putExtra("graphicsSharpness", (sbSharpness?.value ?: 50f).toString())
                        container.putExtra("graphicsPostFXMode", (spPostFXMode?.selectedItemPosition ?: 0).toString())
                        container.putExtra("graphicsColorMode", "0")
                    }
                    container.saveData()
                }
                Toast.makeText(activity, "Preset saved", Toast.LENGTH_SHORT).show()
            }
        }

        if (vkRenderer == null) return

        // Position + 2 is the renderer mode: 2 SGSR, 3 FSR-style (an SGSR variant), 4 Lanczos 2, 5 Color Boost, 6 AMD FSR 1.0 (EASU + RCAS).
        // Position 5 (mode 7) is the in-game temporal upscaler: only for a game that provides motion vectors (see LinuxUpscale).
        val temporalOk = linuxSession && LinuxUpscale.temporalSupported(shortcut, container, gameProfile)
        sgsr2Fallback = temporalOk && "Lowest" == LinuxUpscale.lightingQuality(gameProfile)
        // The list is the path's declared upscalers the game can use (core: FeatureRegistry); position plus two stays the persisted integer.
        val upscalerPlugins: List<UpscalerPlugin> =
            UpscalerFeatures.sidebarUpscalers(linuxSession, if (temporalOk) "temporal" else "")
        val upscalerLabels = Array(upscalerPlugins.size) { UpscalerFeatures.sidebarLabel(upscalerPlugins[it], sgsr2Fallback) }
        val sgsr2Ui = arrayOfNulls<Runnable>(1)
        if (spUpscalerMode != null) {
            val a = SidebarSpinners.adapter(activity, upscalerLabels)
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spUpscalerMode.adapter = a
            spUpscalerMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (swEnableFSR != null && swEnableFSR.isChecked) {
                        vkRenderer.setFilterMode(compositorFilterMode(upscalerMode(pos)))
                        if (linuxSession) vkRenderer.setGameWindowZoom(upscalerMode(pos) != LinuxUpscale.MODE_SGSR2 || sgsr2Fallback || host.gameWindowZoomConfigured)
                    }
                    sgsr2Ui[0]?.run()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        var savedSharp = if (container != null) host.sessionSetting("graphicsSharpness") else ""
        // The in-game temporal upscaler keeps its own sharpening strength.
        if (linuxSession && LinuxUpscale.selected(shortcut, container)) savedSharp = LinuxUpscale.extra(shortcut, container, LinuxUpscale.SHARPNESS, "30")
        val initSharp = if (savedSharp.isEmpty()) 50f else savedSharp.toFloat()
        if (sbSharpness != null) {
            sbSharpness.value = initSharp
            vkRenderer.setSharpness(initSharp / 100f)
            sbSharpness.setOnValueChangeListener { _, v, isFinal ->
                if (spUpscalerMode != null && swEnableFSR != null && swEnableFSR.isChecked
                    && upscalerMode(spUpscalerMode.selectedItemPosition) == LinuxUpscale.MODE_SGSR2) {
                    if (isFinal) SessionSettings.saveUpscaleExtra(shortcut, container, LinuxUpscale.SHARPNESS, Math.round(v).toString())
                    if (sgsr2Fallback) vkRenderer.setSharpness(v / 100f)   // the FSR-style fallback sharpens through the compositor
                } else vkRenderer.setSharpness(v / 100f)
            }
        }

        val updateSharpnessVis = Runnable {
            val fsrOn = swEnableFSR != null && swEnableFSR.isChecked
            val dlsOn = spPostFXMode != null && spPostFXMode.selectedItemPosition == 1
            val vis = if (fsrOn || dlsOn) View.VISIBLE else View.GONE
            lblSharpnessHeader?.visibility = vis
            sbSharpness?.visibility = vis
        }

        var savedFilter = if (container != null) container!!.getExtra("graphicsFilterMode") else ""
        if (shortcut != null && linuxSession && GameProfiles.extra(shortcut, gameProfile, "graphicsFilterMode").isNotEmpty())
            savedFilter = GameProfiles.extra(shortcut, gameProfile, "graphicsFilterMode")
        val fsrOn = savedFilter.isNotEmpty() && savedFilter.toInt() > 0
        if (swEnableFSR != null) {
            swEnableFSR.isChecked = fsrOn
            spUpscalerMode?.visibility = if (fsrOn) View.VISIBLE else View.GONE
            if (fsrOn) {
                // The mode the container was saved with (SGSR 2, FSR-style 3, Lanczos 2 = 4, Color Boost 5, AMD FSR 1.0 = 6), not the spinner's first item.
                val savedMode = savedFilter.toInt()
                val savedPosition = UpscalerFeatures.positionOfFilterMode(savedMode)
                if (spUpscalerMode != null && savedPosition >= 0 && savedPosition < upscalerLabels.size)
                    spUpscalerMode.setSelection(savedPosition)
                val appliedMode = if (spUpscalerMode != null) upscalerMode(spUpscalerMode.selectedItemPosition) else 2
                vkRenderer.setFilterMode(compositorFilterMode(appliedMode))
                // An upscaler has nothing to scale up while a game's window sits 1:1 in a native-size container: scale the window.
                // The in-game temporal upscaler already made the window the size of the container.
                if (linuxSession) vkRenderer.setGameWindowZoom(appliedMode != LinuxUpscale.MODE_SGSR2 || sgsr2Fallback || host.gameWindowZoomConfigured)
            }
            swEnableFSR.setOnCheckedChangeListener { _, checked ->
                if (linuxSession) vkRenderer.setGameWindowZoom(checked || host.gameWindowZoomConfigured)
                spUpscalerMode?.visibility = if (checked) View.VISIBLE else View.GONE
                vkRenderer.setFilterMode(
                    if (checked) compositorFilterMode(if (spUpscalerMode != null) upscalerMode(spUpscalerMode.selectedItemPosition) else 2)
                    else (container?.rendererFilterMode ?: 0))
                updateSharpnessVis.run()
                sgsr2Ui[0]?.run()
            }
        }

        val pfxLabels = arrayOf("None", "DLS", "CRT", "HDR", "Natural")
        if (spPostFXMode != null) {
            val a = SidebarSpinners.adapter(activity, pfxLabels)
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spPostFXMode.adapter = a

            val savedPFX = if (container != null) host.sessionSetting("graphicsPostFXMode") else ""
            var initPFX = if (savedPFX.isEmpty()) 0 else savedPFX.toInt()
            if (initPFX < 0 || initPFX >= pfxLabels.size) initPFX = 0

            spPostFXMode.setSelection(initPFX, false)
            if (initPFX > 0) vkRenderer.setPostFXMode(initPFX)

            spPostFXMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    vkRenderer.setPostFXMode(pos)
                    updateSharpnessVis.run()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        val savedPFXInit = if (container != null) host.sessionSetting("graphicsPostFXMode") else ""
        val dlsRestored = savedPFXInit.isNotEmpty() && savedPFXInit.toInt() == 1
        val sharpVis = if (fsrOn || dlsRestored) View.VISIBLE else View.GONE
        lblSharpnessHeader?.visibility = sharpVis
        sbSharpness?.visibility = sharpVis

        // SGSR 2 (temporal), the in-game upscaler: the two resolutions and its settings. Applied to the next launch.
        val tvUpscaleInfo = activity.findViewById<TextView?>(R.id.TVUpscaleInfo)
        val tvUpscaleHint = activity.findViewById<TextView?>(R.id.TVUpscaleHint)
        val llSgsr2 = activity.findViewById<View?>(R.id.LLSgsr2Options)
        val spSgsr2Res = activity.findViewById<Spinner?>(R.id.SPSgsr2Res)
        val spSgsr2Aspect = activity.findViewById<Spinner?>(R.id.SPSgsr2Aspect)
        val spSgsr2AA = activity.findViewById<Spinner?>(R.id.SPSgsr2AA)
        val spSgsr2Shadows = activity.findViewById<Spinner?>(R.id.SPSgsr2Shadows)
        val swSgsr2Velocity = activity.findViewById<Switch?>(R.id.SWSgsr2Velocity)
        val sgsr2Ready = booleanArrayOf(false)
        sgsr2Ui[0] = Runnable {
            val on = temporalOk && swEnableFSR != null && swEnableFSR.isChecked && spUpscalerMode != null
                && upscalerMode(spUpscalerMode.selectedItemPosition) == LinuxUpscale.MODE_SGSR2
            llSgsr2?.visibility = if (on) View.VISIBLE else View.GONE
            val fallbackOn = on && sgsr2Fallback
            tvUpscaleInfo?.text = LinuxUpscale.describe(shortcut, container) + (if (fallbackOn) "\n" + LinuxUpscale.FALLBACK_NOTE else "")
            if (tvUpscaleHint != null) {
                val reason = if (fallbackOn) LinuxUpscale.FALLBACK_NOTE
                else if (linuxSession && swEnableFSR != null && swEnableFSR.isChecked)
                    LinuxUpscale.unavailableReason(shortcut, container, gameProfile) else ""
                tvUpscaleHint.text = reason
                tvUpscaleHint.visibility = if (reason.isEmpty()) View.GONE else View.VISIBLE
            }
            if (on && sbSharpness != null && sgsr2Ready[0])
                sbSharpness.value = LinuxUpscale.extra(shortcut, container, LinuxUpscale.SHARPNESS, "30").toFloat()
        }
        if (temporalOk) {
            bindUpscaleSpinner(spSgsr2Res, LinuxUpscale.GAME_RESOLUTIONS, LinuxUpscale.GAME_RESOLUTIONS, LinuxUpscale.GAME_RESOLUTION,
                LinuxUpscale.DEFAULT_GAME_RESOLUTION, shortcut, container, sgsr2Ui[0])
            bindUpscaleSpinner(spSgsr2Aspect, arrayOf("Auto", "Stretch", "Fit (border)"), LinuxUpscale.ASPECTS, LinuxUpscale.ASPECT,
                "auto", shortcut, container, sgsr2Ui[0])
            bindUpscaleSpinner(spSgsr2AA, arrayOf("None", "FXAA", "SMAA"), LinuxUpscale.ANTIALIASES, LinuxUpscale.ANTIALIAS,
                "smaa", shortcut, container, sgsr2Ui[0])
            bindUpscaleSpinner(spSgsr2Shadows, arrayOf("Auto (min. Low)", "Lowest", "Low", "Normal", "High"), LinuxUpscale.SHADOW_QUALITIES,
                LinuxUpscale.SHADOWS, "auto", shortcut, container, sgsr2Ui[0])
            if (swSgsr2Velocity != null) {
                swSgsr2Velocity.isChecked = "0" != LinuxUpscale.extra(shortcut, container, LinuxUpscale.VELOCITY, "1")
                swSgsr2Velocity.setOnCheckedChangeListener { _, checked ->
                    SessionSettings.saveUpscaleExtra(shortcut, container, LinuxUpscale.VELOCITY, if (checked) "1" else "0")
                }
            }
        }
        sgsr2Ready[0] = true
        sgsr2Ui[0]!!.run()

        // Frame Generation (LSFG): a Vulkan layer inside the game, adjustable live because the
        // layer reloads conf.toml on change. Only reachable when armed at launch, since the layer
        // cannot be injected into an already-running Vulkan instance.
        // A Linux container with the layer loaded also offers the Engine choice: ZeroFG needs no Lossless.dll, so the controls are
        // reachable without one, and the engine can be switched live (the compositor rebuilds its frame generation on the next frame).
        val engineChoice = container != null && container!!.isLinux && FrameGenerationFeatures.offered(true)
            && (LsfgManager.isLayerEnabled(container) || LsfgManager.ENGINE_ZEROFG == LsfgManager.getEngine(container))
        val lsfgArmed = engineChoice || (container != null && FrameGenerationFeatures.offered(container!!.isLinux)
            && LsfgManager.isArmed(activity, container))
        llFrameGenOptions?.visibility = View.VISIBLE
        // What the shown engine allows: the multiplier needs an available engine; the flow scale is LSFG's.
        val updateFrameGenControls = {
            val ready = !engineChoice || LsfgManager.isEngineAvailable(activity, LsfgManager.getEngine(container))
            val lsfgEngine = !engineChoice || LsfgManager.ENGINE_LSFG == LsfgManager.getEngine(container)
            spFrameGenEngine?.visibility = if (engineChoice) View.VISIBLE else View.GONE
            lblFrameGenEngine?.visibility = if (engineChoice) View.VISIBLE else View.GONE
            spFrameGenFPS?.visibility = if (lsfgArmed && ready) View.VISIBLE else View.GONE
            lblFrameGenFlow?.visibility = if (lsfgArmed && ready && lsfgEngine) View.VISIBLE else View.GONE
            sbFrameGenFlow?.visibility = if (lsfgArmed && ready && lsfgEngine) View.VISIBLE else View.GONE
            if (tvFrameGenHint != null) {
                tvFrameGenHint.visibility = if (lsfgArmed && ready) View.GONE else View.VISIBLE
                if (tvFrameGenHint is TextView) {
                    val layerOff = container != null && (engineChoice || LsfgManager.hasDll(activity)) && !LsfgManager.isLayerEnabled(container)
                        && LsfgManager.ENGINE_ZEROFG != LsfgManager.getEngine(container)
                    tvFrameGenHint.text = if (layerOff)
                        "Frame generation is switched off for this game and is not loaded. Turn it on in the " +
                            (if (shortcut != null && container!!.isLinux) "shortcut's" else "container's") + " Frame generation settings, then relaunch."
                    else if (engineChoice) activity.getString(R.string.frame_generation_engine_lsfg_needs_dll)
                    else "Import Lossless.dll in Settings > Components > Frame Generation, then relaunch."
                }
            }
        }
        updateFrameGenControls()

        if (engineChoice && spFrameGenEngine != null) {
            val engineValues = arrayOf(LsfgManager.ENGINE_LSFG, LsfgManager.ENGINE_ZEROFG)
            val engineLabels = arrayOf(
                activity.getString(R.string.frame_generation_engine_lsfg), activity.getString(R.string.frame_generation_engine_zerofg))
            val engineAdapter = SidebarSpinners.adapter(activity, engineLabels)
            engineAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spFrameGenEngine.adapter = engineAdapter
            spFrameGenEngine.setSelection(engineValues.indexOf(LsfgManager.getEngine(container)).coerceAtLeast(0), false)
            spFrameGenEngine.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (pos < 0 || pos >= engineValues.size) return
                    val now = LsfgManager.getEngine(container)
                    if (engineValues[pos] == now) return
                    if (!LsfgManager.isEngineAvailable(activity, engineValues[pos])) {
                        // LSFG without a Lossless.dll: refuse, put the choice back.
                        Toast.makeText(activity, R.string.frame_generation_engine_lsfg_needs_dll, Toast.LENGTH_LONG).show()
                        spFrameGenEngine.setSelection(engineValues.indexOf(now).coerceAtLeast(0), false)
                        return
                    }
                    val multiplierPos = spFrameGenFPS?.selectedItemPosition ?: -1
                    val multipliers = intArrayOf(LsfgManager.RUNTIME_OFF_MULTIPLIER, 2, 3, 4)
                    val mul = if (multiplierPos >= 0 && multiplierPos < multipliers.size) multipliers[multiplierPos] else LsfgManager.getMultiplier(container)
                    val flow = sbFrameGenFlow?.value ?: LsfgManager.getFlowScale(activity, container)
                    applyFrameGenerationEngine(engineValues[pos], mul, flow)
                    updateFrameGenControls()
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        if (lsfgArmed && spFrameGenFPS != null) {
            val fgSpinner: Spinner = spFrameGenFPS
            val fgFlow = sbFrameGenFlow
            val fgMultipliers = intArrayOf(LsfgManager.RUNTIME_OFF_MULTIPLIER, 2, 3, 4)
            val fgLabels = arrayOf("Off", "2x", "3x", "4x")

            val a = SidebarSpinners.adapter(activity, fgLabels)
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            fgSpinner.adapter = a

            val currentMultiplier = LsfgManager.getMultiplier(container)
            var selected = 0
            for (i in fgMultipliers.indices) if (fgMultipliers[i] == currentMultiplier) selected = i
            fgSpinner.setSelection(selected, false)

            fgSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    val flow = fgFlow?.value ?: LsfgManager.getFlowScale(activity, container)
                    applyFrameGeneration(fgMultipliers[pos], flow)
                }

                override fun onNothingSelected(p: AdapterView<*>?) {}
            }

            if (fgFlow != null) {
                fgFlow.setMinValue(0.25f)
                fgFlow.setMaxValue(1.0f)
                fgFlow.setStep(0.05f)
                fgFlow.value = LsfgManager.getFlowScale(activity, container)
                fgFlow.setOnValueChangeListener { _, value, isFinal ->
                    // Apply on release only: each change recreates the layer's swapchain.
                    if (!isFinal) return@setOnValueChangeListener
                    val pos = fgSpinner.selectedItemPosition
                    val mul = if (pos >= 0 && pos < fgMultipliers.size) fgMultipliers[pos] else LsfgManager.getMultiplier(container)
                    applyFrameGeneration(mul, value)
                }
            }
        }
    }

    /**
     * A change from the sidebar: kept on the shortcut when the session's multiplier came from the shortcut (or its game
     * profile), else on the container. "Off" is kept like any other choice.
     */
    private fun applyFrameGenerationEngine(engine: String, multiplier: Int, flowScale: Float) {
        val container = container!!
        val shortcut = shortcut
        val ownSettings = shortcut != null && container.isLinux
            && GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_MULTIPLIER).isNotEmpty()
        if (ownSettings) {
            shortcut!!.putExtra(LsfgManager.EXTRA_ENGINE, engine)
            shortcut.putExtra(LsfgManager.EXTRA_MULTIPLIER, (if (multiplier >= 2) multiplier else LsfgManager.MULTIPLIER_OFF).toString())
            shortcut.saveData()
        }
        LsfgManager.applyRuntimeEngine(activity, container, engine, multiplier, flowScale, !ownSettings)
    }

    private fun applyFrameGeneration(multiplier: Int, flowScale: Float) {
        val container = container!!
        val shortcut = shortcut
        val ownSettings = shortcut != null && container.isLinux
            && GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_MULTIPLIER).isNotEmpty()
        if (ownSettings) {
            shortcut!!.putExtra(LsfgManager.EXTRA_MULTIPLIER, (if (multiplier >= 2) multiplier else LsfgManager.MULTIPLIER_OFF).toString())
            shortcut.putExtra(LsfgManager.EXTRA_FLOW_SCALE, String.format(Locale.US, "%.2f", flowScale))
            shortcut.saveData()
        }
        LsfgManager.applyRuntimeConfig(activity, container, multiplier, flowScale, !ownSettings)
    }
}
