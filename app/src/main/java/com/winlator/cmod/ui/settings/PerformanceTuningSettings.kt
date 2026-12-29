package com.winlator.cmod.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.preference.PreferenceManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.perf.PerformanceTuning

private val tuningLabels = listOf("Sustained performance", "Boost thread priority", "Prefer performance cores", "GPU turbo", "Prime cores for main and render threads", "CPU speed target")
private val tuningHelp = listOf(
    "Ask Android for a sustainable performance policy. Requires device support and can reduce peak speed.",
    "Try higher priority for game threads and audio/render workers. Android may deny the request.",
    "Keep game threads on cores at least 70% as fast as the fastest core, within your CPU selection. May keep all cores on 8 Elite.",
    "Unavailable: the legacy KGSL override caused severe performance regressions. Saved On values are ignored.",
    "Linux games only. Put the game's main thread and its Vulkan render threads on the fastest (prime) cores and keep its other threads on the remaining cores. Needs a CPU with distinct prime cores (the two on 8 Elite); does nothing on other CPUs.",
    "Ask Android for a faster CPU while the game is below this frame rate, never more than the screen or the FPS limit can show. Maximum asks all the time. Higher targets use more power and heat, and a hot device slows down. Helps games limited by the CPU, not by the GPU. Needs Android 12 or newer."
)
private val cpuLevels = PerformanceTuning.cpuLevels()

internal class PerformanceTuningEditorState(shortcut: Shortcut) {
    val values = mutableStateMapOf<String, String>().apply {
        PerformanceTuning.KEYS.forEach { put(it, shortcut.getExtra(it, "")) }
    }
    fun saveTo(shortcut: Shortcut) {
        PerformanceTuning.KEYS.forEach { shortcut.putExtra(it, values[it]?.ifEmpty { null }) }
    }
}

@Composable
private fun FramePipelineDiagnosticsToggle() {
    val prefs = PreferenceManager.getDefaultSharedPreferences(LocalContext.current)
    val key = com.winlator.cmod.linux.FramePipelineDiagnostics.KEY
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(key, false)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key || changed == null) enabled = prefs.getBoolean(key, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    SettingToggle("Frame pipeline diagnostics", enabled,
        description = "Global setting for all games. Restart the game after changing this. Frame counters appear in the overlay and in the Performance tab of the in-game sidebar.") {
        prefs.edit().putBoolean(key, it).apply()
    }
}

@Composable
internal fun PerformanceTuningGlobalCard() {
    val prefs = PreferenceManager.getDefaultSharedPreferences(LocalContext.current)
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    SettingsCard {
        Text("Defaults for every game. Shortcuts can override each option. All options start off.", Modifier.padding(14.dp))
        SettingsDivider()
        FramePipelineDiagnosticsToggle()
        tuningLabels.forEachIndexed { i, label ->
            SettingsDivider()
            @Suppress("UNUSED_EXPRESSION") revision
            if (i == PerformanceTuning.CPU_HINTS) {
                SettingMappedChoice(label, PerformanceTuning.globalCpuLevel(LocalContext.current), cpuLevels) {
                    prefs.edit().putString(PerformanceTuning.KEYS[i], it).apply()
                }
                Text(tuningHelp[i], Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall)
            } else SettingToggle(label, i != 3 && prefs.getBoolean(PerformanceTuning.KEYS[i], false), enabled = i != 3, description = tuningHelp[i]) {
                prefs.edit().putBoolean(PerformanceTuning.KEYS[i], it).apply()
            }
        }
    }
}

@Composable
internal fun PerformanceTuningGameCard(state: PerformanceTuningEditorState, onChanged: () -> Unit = {}) {
    val prefs = PreferenceManager.getDefaultSharedPreferences(LocalContext.current)
    SettingsCard {
        FramePipelineDiagnosticsToggle()
        SettingsDivider()
        Text("Overrides apply to this game in Linux and Wine. Requests are restored when the session ends or goes into the background.", Modifier.padding(14.dp))
        tuningLabels.forEachIndexed { i, label ->
            SettingsDivider()
            val key = PerformanceTuning.KEYS[i]
            if (i == 3) SettingToggle(label, false, enabled = false) {}
            else if (i == PerformanceTuning.CPU_HINTS) {
                val global = PerformanceTuning.globalCpuLevel(LocalContext.current)
                SettingMappedChoice(label, state.values[key] ?: "",
                    linkedMapOf("" to "Inherit global (${cpuLevels[global] ?: global})").apply { putAll(cpuLevels) }) { state.values[key] = it; onChanged() }
            }
            else SettingMappedChoice(label, state.values[key] ?: "", linkedMapOf(
                "" to "Inherit global (${if (prefs.getBoolean(key, false)) "On" else "Off"})", "1" to "On", "0" to "Off"
            )) { state.values[key] = it; onChanged() }
            Text(tuningHelp[i], Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}
