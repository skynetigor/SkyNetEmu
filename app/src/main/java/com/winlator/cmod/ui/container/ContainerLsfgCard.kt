package com.winlator.cmod.ui.container

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.winlator.cmod.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.cmod.container.Container
import com.winlator.cmod.lsfg.LsfgManager
import com.winlator.cmod.ui.settings.SettingChoice
import com.winlator.cmod.ui.settings.SettingsCard
import com.winlator.cmod.ui.settings.SettingsDivider
import java.util.Locale

private val multiplierEntries = listOf("Off", "2x", "3x", "4x")
private val flowScaleEntries = listOf("0.25", "0.50", "0.75", "0.80", "1.00")
private val presentModeEntries = listOf(LsfgManager.PRESENT_MODE_MAILBOX, LsfgManager.PRESENT_MODE_FIFO)
private val performanceEntries = listOf("On", "Off")

internal fun formatFlowScale(value: Float) = String.format(Locale.US, "%.2f", value)

private fun multiplierLabel(multiplier: Int) = if (multiplier >= 2) "${multiplier}x" else "Off"
private fun onOff(value: Boolean) = if (value) "On" else "Off"

/**
 * Per-container frame generation: the multiplier ("Off" by default) and optional overrides of the
 * app-wide defaults. Lossless.dll itself is imported once, under Settings > Components.
 */
@Composable
internal fun ContainerLsfgCard(container: Container) {
    val context = LocalContext.current

    val defaultFlow = remember { "Default (${formatFlowScale(LsfgManager.getDefaultFlowScale(context))})" }
    val defaultPerformance = remember { "Default (${onOff(LsfgManager.getDefaultPerformanceMode(context))})" }
    val defaultPresent = remember { "Default (${LsfgManager.getDefaultPresentMode(context)})" }

    var layer by remember { mutableStateOf(onOff(LsfgManager.isContainerLayerEnabled(container))) }
    var multiplier by remember { mutableStateOf(multiplierLabel(LsfgManager.getMultiplier(container))) }
    var flowScale by remember {
        mutableStateOf(LsfgManager.getFlowScaleOverride(container)?.let(::formatFlowScale) ?: defaultFlow)
    }
    var performanceMode by remember {
        mutableStateOf(LsfgManager.getPerformanceModeOverride(container)?.let(::onOff) ?: defaultPerformance)
    }
    var presentMode by remember { mutableStateOf(LsfgManager.getPresentModeOverride(container) ?: defaultPresent) }
    val hasDll = remember { LsfgManager.hasDll(context) }
    // Both a Linux and a Windows container offer ZeroFG (it runs in the app's Vulkan renderer); LSFG needs the imported Lossless.dll.
    // A Windows ARM64 native program cannot load the Lossless Scaling layer (its injection DLL is x64): ZeroFG is its only engine.
    val nativeArm64 = LsfgManager.isNativeArm64(container)
    val engineChoice = !nativeArm64
    val lsfgLabel = stringResource(R.string.frame_generation_engine_lsfg)
    val zerofgLabel = stringResource(R.string.frame_generation_engine_zerofg)
    var engine by remember { mutableStateOf(LsfgManager.getContainerEngine(container)) }
    val lsfgEngine = !nativeArm64 && (!engineChoice || engine == LsfgManager.ENGINE_LSFG)

    SettingsCard {
        Text(
            if (engineChoice) "Frame Generation" else "Frame Generation (LSFG)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
        SettingsDivider()
        // The one switch for frame generation, whatever the engine: Off leaves it out of the pipeline entirely.
        SettingChoice("Load Frame Generation", layer, performanceEntries) {
            layer = it
            LsfgManager.setLayerEnabled(container, it == "On")
        }
        Text(
            if (layer == "Off") "Off: frame generation is left out of the pipeline completely, with any engine, and the in-game menu cannot turn it on."
            else "On: frame generation is loaded (Lossless Scaling once Lossless.dll is imported), so the in-game menu can switch the multiplier live. The engine below only chooses which one runs.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        SettingsDivider()
        if (engineChoice) {
            SettingChoice(stringResource(R.string.frame_generation_engine), if (engine == LsfgManager.ENGINE_ZEROFG) zerofgLabel else lsfgLabel, listOf(lsfgLabel, zerofgLabel)) {
                engine = if (it == zerofgLabel) LsfgManager.ENGINE_ZEROFG else LsfgManager.ENGINE_LSFG
                LsfgManager.setEngine(container, engine)
            }
            SettingsDivider()
        }
        SettingChoice("Multiplier", multiplier, multiplierEntries) {
            multiplier = it
            LsfgManager.setMultiplier(container, if (it == "Off") LsfgManager.MULTIPLIER_OFF else it.removeSuffix("x").toInt())
        }
        if (layer == "On" && multiplier != "Off" && lsfgEngine && !hasDll) {
            Text(
                stringResource(R.string.frame_generation_engine_lsfg_needs_dll),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }
        // The flow scale and the performance model are LSFG's: hidden for ZeroFG.
        if (lsfgEngine) {
            SettingsDivider()
            SettingChoice("Flow Scale", flowScale, listOf(defaultFlow) + flowScaleEntries) {
                flowScale = it
                LsfgManager.setFlowScale(container, if (it == defaultFlow) null else it.toFloat())
            }
            SettingsDivider()
            SettingChoice("Performance Mode", performanceMode, listOf(defaultPerformance) + performanceEntries) {
                performanceMode = it
                LsfgManager.setPerformanceMode(container, if (it == defaultPerformance) null else it == "On")
            }
        }
        SettingsDivider()
        SettingChoice("Present Mode", presentMode, listOf(defaultPresent) + presentModeEntries) {
            presentMode = it
            LsfgManager.setPresentMode(container, if (it == defaultPresent) null else it)
        }
        Text(
            if (lsfgEngine) "Uses the lsfg-vk Vulkan layer, so it applies to DXVK, VKD3D, Vulkan and Zink games. Defaults are set in Settings > Components > Frame Generation. Changes take effect on the next launch."
            else "ZeroFG is built in and needs no Lossless.dll. It runs in the app's Vulkan renderer, so it works for Linux and Windows games alike, but not with the OpenGL (native EGL) or DisplayX output. Changes take effect on the next launch.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

/** Shown while creating a container: there is no container folder yet to hold Lossless.dll. */
@Composable
internal fun ContainerLsfgUnavailableCard() {
    SettingsCard {
        Text(
            "Frame Generation (LSFG)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
        SettingsDivider()
        Text(
            "Create the container first, then edit it to choose a frame generation multiplier.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}
