package com.winlator.cmod.lsfg

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.skynetemu.app.features.FrameGenerationFeature
import com.winlator.cmod.container.Container
import java.util.Locale

/**
 * Settings resolution of frame generation: the app-wide defaults (preferences), the container's overrides (extras) and the running
 * session's overrides (a shortcut's values, which win while its session lasts). `LsfgManager` delegates here; the extra and pref names
 * are the constants of [FrameGenerationFeature]. Resolution order for each value: session, container override, app-wide default.
 */
internal object LsfgSettings {
    /** Legacy per-container switch, folded into the multiplier ("Off") by [getMultiplier]. */
    private const val EXTRA_ENABLED = "lsfgEnabled"

    const val MULTIPLIER_OFF = 0
    const val DEFAULT_MULTIPLIER = MULTIPLIER_OFF
    const val DEFAULT_FLOW_SCALE = 0.80f

    // A shortcut may carry its own values; they apply to the session started from it (set when it starts, cleared when it ends).
    @Volatile private var sessionMultiplier: Int? = null
    @Volatile private var sessionFlowScale: Float? = null
    @Volatile private var sessionLayer: Boolean? = null
    @Volatile private var sessionPresentMode: String? = null
    @Volatile private var sessionPerformance: Boolean? = null
    @Volatile private var sessionEngine: String? = null

    private fun prefs(context: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

    // ---- Global defaults ----

    fun getDefaultFlowScale(context: Context): Float =
        clampFlowScale(prefs(context).getFloat(FrameGenerationFeature.PREF_FLOW_SCALE, DEFAULT_FLOW_SCALE))

    fun setDefaultFlowScale(context: Context, flowScale: Float) {
        prefs(context).edit().putFloat(FrameGenerationFeature.PREF_FLOW_SCALE, clampFlowScale(flowScale)).apply()
    }

    fun getDefaultPerformanceMode(context: Context): Boolean =
        prefs(context).getBoolean(FrameGenerationFeature.PREF_PERFORMANCE_MODE, true)

    fun setDefaultPerformanceMode(context: Context, performanceMode: Boolean) {
        prefs(context).edit().putBoolean(FrameGenerationFeature.PREF_PERFORMANCE_MODE, performanceMode).apply()
    }

    /** Mailbox by default: the layer already paces to vsync, and a FIFO queue underneath it breaks the display cadence. */
    fun getDefaultPresentMode(context: Context): String =
        normalizePresentMode(prefs(context).getString(FrameGenerationFeature.PREF_PRESENT_MODE, FrameGenerationFeature.PRESENT_MODE_MAILBOX))

    fun setDefaultPresentMode(context: Context, presentMode: String?) {
        prefs(context).edit().putString(FrameGenerationFeature.PREF_PRESENT_MODE, normalizePresentMode(presentMode)).apply()
    }

    // ---- Session ----

    fun beginSession(multiplier: Int?, flowScale: Float?, layer: Boolean?, presentMode: String?, performance: Boolean?, engine: String? = null) {
        sessionEngine = engine?.let { normalizeSessionEngine(it) }
        sessionMultiplier = multiplier
        sessionFlowScale = flowScale?.let { clampFlowScale(it) }
        sessionLayer = layer
        sessionPresentMode = presentMode?.let { normalizePresentMode(it) }
        sessionPerformance = performance
    }

    fun endSession() {
        sessionMultiplier = null
        sessionFlowScale = null
        sessionLayer = null
        sessionPresentMode = null
        sessionPerformance = null
        sessionEngine = null
    }

    /** The values of a running session changed in game (a shortcut's own; the container keeps its settings). */
    fun setSessionRuntime(multiplier: Int, flowScale: Float) {
        sessionMultiplier = multiplier
        sessionFlowScale = clampFlowScale(flowScale)
    }

    // ---- Engine ----

    /**
     * The engine of this container's sessions: the session's (a shortcut's), else the container's own, else "lsfg" (what every build before
     * the engine switch did). Only a Linux container can use ZeroFG; the Windows path keeps the guest layer.
     */
    fun getEngine(container: Container): String =
        if (!container.isLinux) FrameGenerationFeature.ENGINE_LSFG else sessionEngine ?: getContainerEngine(container)

    /** The container's stored engine; absent (or unknown) means "lsfg". */
    fun getContainerEngine(container: Container): String =
        normalizeEngine(container.getExtra(FrameGenerationFeature.EXTRA_ENGINE, null))

    fun setEngine(container: Container, engine: String) {
        container.putExtra(FrameGenerationFeature.EXTRA_ENGINE, normalizeEngine(engine))
        container.saveData()
    }

    /** The values of a running session's engine changed in game (a shortcut's own). */
    fun setSessionEngine(engine: String) {
        sessionEngine = normalizeEngine(engine)
    }

    /**
     * The engine a NEW shortcut or container starts with, decided now and stored by the new item only: "lsfg" when a Lossless.dll is
     * imported, else "zerofg" (so frame generation works out of the box). Existing items are never changed.
     */
    fun defaultEngineForNew(context: Context): String =
        if (LsfgDll.has(context)) FrameGenerationFeature.ENGINE_LSFG else FrameGenerationFeature.ENGINE_ZEROFG

    /** LSFG is available with a Lossless.dll; ZeroFG is built in (the renderer decides at start whether the device can run it); "off" runs nothing. */
    fun isEngineAvailable(context: Context, engine: String): Boolean = when {
        FrameGenerationFeature.ENGINE_OFF == engine -> false
        normalizeEngine(engine) == FrameGenerationFeature.ENGINE_ZEROFG -> true
        else -> LsfgDll.has(context)
    }

    /** A container's, the sidebar's and an old caller's engine: "zerofg" or else "lsfg". "off" is not one of them (it is a shortcut's alone). */
    fun normalizeEngine(value: String?): String =
        if (FrameGenerationFeature.ENGINE_ZEROFG == value) FrameGenerationFeature.ENGINE_ZEROFG else FrameGenerationFeature.ENGINE_LSFG

    /** The engine of a session that a shortcut starts: as [normalizeEngine], and "off" stays "off". */
    fun normalizeSessionEngine(value: String?): String =
        if (FrameGenerationFeature.ENGINE_OFF == value) FrameGenerationFeature.ENGINE_OFF else normalizeEngine(value)

    /** True when this session's shortcut switched frame generation off: nothing of it is armed and the sidebar offers none of it. */
    fun isEngineOff(container: Container): Boolean = FrameGenerationFeature.ENGINE_OFF == getEngine(container)

    // ---- Container settings ----

    /** Whether the layer is loaded into the game (when Lossless.dll is imported): the session's choice, else the container's. */
    fun isLayerEnabled(container: Container): Boolean = sessionLayer ?: isContainerLayerEnabled(container)

    fun isContainerLayerEnabled(container: Container): Boolean = "0" != container.getExtra(FrameGenerationFeature.EXTRA_LAYER)

    fun setLayerEnabled(container: Container, enabled: Boolean) {
        container.putExtra(FrameGenerationFeature.EXTRA_LAYER, if (enabled) null else "0")
        container.saveData()
    }

    /** 0 ([MULTIPLIER_OFF]) or 2..4. There is no separate enable switch. */
    fun getMultiplier(container: Container): Int {
        val session = sessionMultiplier
        if (session != null) return if (session < 2) MULTIPLIER_OFF else minOf(4, session)
        migrateLegacySwitch(container)
        return try {
            val value = container.getExtra(FrameGenerationFeature.EXTRA_MULTIPLIER, DEFAULT_MULTIPLIER.toString()).toInt()
            if (value < 2) MULTIPLIER_OFF else minOf(4, value)
        } catch (e: NumberFormatException) {
            DEFAULT_MULTIPLIER
        }
    }

    fun setMultiplier(container: Container, multiplier: Int) {
        container.putExtra(EXTRA_ENABLED, null)
        container.putExtra(FrameGenerationFeature.EXTRA_MULTIPLIER, (if (multiplier < 2) MULTIPLIER_OFF else minOf(4, multiplier)).toString())
        container.saveData()
    }

    /** The old per-container switch: switched off meant Off whatever the stored multiplier was. */
    private fun migrateLegacySwitch(container: Container) {
        val legacy = container.getExtra(EXTRA_ENABLED, null) ?: return
        val multiplier = container.getExtra(FrameGenerationFeature.EXTRA_MULTIPLIER, "2")
        container.putExtra(FrameGenerationFeature.EXTRA_MULTIPLIER, if (parseBool(legacy)) multiplier else MULTIPLIER_OFF.toString())
        container.putExtra(EXTRA_ENABLED, null)
        container.saveData()
    }

    /** Effective flow scale: the session's, else the container's override, else the app-wide default. */
    fun getFlowScale(context: Context, container: Container): Float =
        sessionFlowScale ?: getFlowScaleOverride(container) ?: getDefaultFlowScale(context)

    /** The container's own flow scale, or null when it follows the default. */
    fun getFlowScaleOverride(container: Container): Float? =
        try {
            container.getExtra(FrameGenerationFeature.EXTRA_FLOW_SCALE, null)?.let { clampFlowScale(it.toFloat()) }
        } catch (e: NumberFormatException) {
            null
        }

    /** [flowScale] null to follow the app-wide default. */
    fun setFlowScale(container: Container, flowScale: Float?) {
        container.putExtra(FrameGenerationFeature.EXTRA_FLOW_SCALE, flowScale?.let { formatFlowScale(it) })
        container.saveData()
    }

    fun isPerformanceMode(context: Context, container: Container): Boolean =
        sessionPerformance ?: getPerformanceModeOverride(container) ?: getDefaultPerformanceMode(context)

    fun getPerformanceModeOverride(container: Container): Boolean? =
        container.getExtra(FrameGenerationFeature.EXTRA_PERFORMANCE_MODE, null)?.let { parseBool(it) }

    /** [performanceMode] null to follow the app-wide default. */
    fun setPerformanceMode(container: Container, performanceMode: Boolean?) {
        container.putExtra(FrameGenerationFeature.EXTRA_PERFORMANCE_MODE, performanceMode?.let { if (it) "1" else "0" })
        container.saveData()
    }

    fun getPresentMode(context: Context, container: Container): String =
        sessionPresentMode ?: getPresentModeOverride(container) ?: getDefaultPresentMode(context)

    fun getPresentModeOverride(container: Container): String? =
        container.getExtra(FrameGenerationFeature.EXTRA_PRESENT_MODE, null)?.let { normalizePresentMode(it) }

    /** [presentMode] null to follow the app-wide default. */
    fun setPresentMode(container: Container, presentMode: String?) {
        container.putExtra(FrameGenerationFeature.EXTRA_PRESENT_MODE, presentMode?.let { normalizePresentMode(it) })
        container.saveData()
    }

    // ---- Value helpers ----

    fun clampFlowScale(value: Float): Float = maxOf(0.25f, minOf(1.0f, value))

    fun formatFlowScale(value: Float): String = String.format(Locale.US, "%.2f", clampFlowScale(value))

    fun normalizePresentMode(value: String?): String =
        if (FrameGenerationFeature.PRESENT_MODE_FIFO == value) FrameGenerationFeature.PRESENT_MODE_FIFO else FrameGenerationFeature.PRESENT_MODE_MAILBOX

    fun parseBool(value: String): Boolean = "1" == value || "true".equals(value, ignoreCase = true)
}
