package com.skynetemu.app.session

import android.os.PowerManager
import android.view.View
import android.widget.AdapterView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.preference.PreferenceManager
import com.winlator.cmod.R
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.FramePipelineDiagnostics
import com.winlator.cmod.perf.PerformanceTuning

/**
 * The performance tab of the sidebar. A control shows the value in effect; changing it sets that value for this game (for every
 * game in a session without a shortcut) and applies it at once. Reset goes back to what the
 * game's profile recommends, and to the app's defaults for the rest.
 */
class SidebarPerformancePresenter(private val host: SidebarHost) {

    private val activity get() = host.activity
    private val preferences by lazy { PreferenceManager.getDefaultSharedPreferences(activity) }

    private val switches = mapOf(
        R.id.SWTuningSustained to PerformanceTuning.SUSTAINED,
        R.id.SWTuningPriority to PerformanceTuning.PRIORITY,
        R.id.SWTuningBigCores to PerformanceTuning.BIG_CORES,
        R.id.SWTuningPrimeCores to PerformanceTuning.PRIME_CORES,
    )
    private val cpuLevels = PerformanceTuning.cpuLevels().entries.toList()

    /** Set while the controls are filled in, so that is not taken for a change by the user. */
    private var filling = false

    private val poll = object : Runnable {
        override fun run() {
            val status = activity.findViewById<TextView?>(R.id.TVTuningStatus) ?: return
            val session = host.performanceSession?.status().orEmpty()
            status.text = if (FramePipelineDiagnostics.enabled()) session + "\n\n" + FramePipelineDiagnostics.display() else session
            status.postDelayed(this, 1000)
        }
    }

    private val sustainedSupported by lazy {
        activity.getSystemService(PowerManager::class.java)?.isSustainedPerformanceModeSupported == true
    }

    fun setup() {
        // The option splits the threads of a Linux game only.
        val prime = if (host.linuxSession) View.VISIBLE else View.GONE
        activity.findViewById<View?>(R.id.SWTuningPrimeCores)?.visibility = prime
        activity.findViewById<View?>(R.id.TVTuningPrimeCores)?.visibility = prime
        activity.findViewById<View?>(R.id.BTResetTuning)?.setOnClickListener {
            set(PerformanceTuning.KEYS.associateWith { key -> if (host.shortcut != null) host.gameProfile?.extras?.get(key) else null })
            fill()
        }

        if (!sustainedSupported) {
            activity.findViewById<Switch?>(R.id.SWTuningSustained)?.isEnabled = false
            activity.findViewById<TextView?>(R.id.TVTuningSustained)?.text = "Not supported by this device."
        }

        val target = activity.findViewById<Spinner?>(R.id.SPCpuSpeedTarget)
        if (target != null) {
            val adapter = SidebarSpinners.adapter(activity, cpuLevels.map { it.value }.toTypedArray())
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            target.adapter = adapter
        }
        fill()
        // Also called by the spinner itself, later, for the selection fill() made: that one is no change.
        target?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val level = cpuLevels[position].key
                if (!filling && position != cpuPosition()) set(mapOf(PerformanceTuning.KEYS[PerformanceTuning.CPU_HINTS] to level))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        for ((id, option) in switches) {
            activity.findViewById<Switch?>(id)?.setOnCheckedChangeListener { _, checked ->
                if (!filling) set(mapOf(PerformanceTuning.KEYS[option] to if (checked) "1" else "0"))
            }
        }
        activity.findViewById<Switch?>(R.id.SWFramePipeline)?.setOnCheckedChangeListener { _, checked ->
            if (!filling) preferences.edit().putBoolean(FramePipelineDiagnostics.KEY, checked).apply()
        }
    }

    /** The tab was opened: current values, and a live status until [stop]. */
    fun start() {
        stop()
        fill()
        poll.run()
    }

    fun stop() {
        activity.findViewById<View?>(R.id.TVTuningStatus)?.removeCallbacks(poll)
    }

    /** The place of the level in effect; a target that is not in the list (a game profile may name any) reads as the nearest one above. */
    private fun cpuPosition(): Int {
        val level = PerformanceTuning.cpuLevel(activity, host.shortcut)
        val exact = cpuLevels.indexOfFirst { it.key == level }
        if (exact >= 0) return exact
        val fps = level.toIntOrNull() ?: return 0
        val above = cpuLevels.indexOfFirst { (it.key.toIntOrNull() ?: 0) >= fps }
        return if (above >= 0) above else cpuLevels.indexOfFirst { it.key == PerformanceTuning.CPU_LEVEL_SCREEN }
    }

    private fun fill() {
        filling = true
        for ((id, option) in switches) {
            activity.findViewById<Switch?>(id)?.isChecked = PerformanceTuning.resolve(activity, host.shortcut, option)
                && (option != PerformanceTuning.SUSTAINED || sustainedSupported)
        }
        activity.findViewById<Spinner?>(R.id.SPCpuSpeedTarget)?.setSelection(cpuPosition(), false)
        activity.findViewById<Switch?>(R.id.SWFramePipeline)?.isChecked = preferences.getBoolean(FramePipelineDiagnostics.KEY, false)
        filling = false
    }

    /** Null drops a value. */
    private fun set(values: Map<String, String?>) {
        val shortcut = host.shortcut
        if (shortcut != null) {
            // The session reads its own copy. The file is read again before it is written: other parts of the sidebar save to it
            // too, and the session's copy does not have their changes.
            val stored = Shortcut(shortcut.container, shortcut.file)
            for ((key, value) in values) {
                shortcut.putExtra(key, value)
                stored.putExtra(key, value)
            }
            stored.saveData()
        } else {
            val edit = preferences.edit()
            for ((key, value) in values) {
                if (value == null) edit.remove(key)
                else if (key == PerformanceTuning.KEYS[PerformanceTuning.CPU_HINTS]) edit.putString(key, value)
                else edit.putBoolean(key, value == "1")
            }
            edit.apply()
        }
        host.performanceSession?.refresh()
    }
}
