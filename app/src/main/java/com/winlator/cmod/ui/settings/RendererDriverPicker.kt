package com.winlator.cmod.ui.settings

import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.winlator.cmod.contents.RendererDriverCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RendererDriverPickerState {
    var options by mutableStateOf(listOf(DriverOption("auto", "Auto", true), DriverOption("system", "System", true)))
    var installing by mutableStateOf<Set<String>>(emptySet())
    var loading by mutableStateOf(true)
    var autoLabel by mutableStateOf("Auto")
    var install: (DriverOption) -> Unit = {}
}

/** Keep downloads and selection alive when the editor switches categories. [forRenderer]: the list is for the screen renderer's driver (see DriverFitter). */
@Composable
internal fun rememberRendererDriverPicker(
    selected: String, forRenderer: Boolean = false, onSelected: (String) -> Unit
): RendererDriverPickerState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A GPU the catalog has no driver for has one Android driver: its own.
    val systemDriver = remember { RendererDriverCatalog.systemOnly(context) }
    val state = remember {
        RendererDriverPickerState().also { if (systemDriver) it.options = listOf(DriverOption("system", "System", true)) }
    }
    val select by rememberUpdatedState(onSelected)
    LaunchedEffect(Unit) {
        if (systemDriver) { state.loading = false; return@LaunchedEffect }
        state.options = loadAdrenoDriverOptions(context, selected, includeRemote = false, forRenderer = forRenderer)
        val remote = loadAdrenoDriverOptions(context, selected, forRenderer = forRenderer)
        // An install may finish while the registry is loading: retain its actual installed ID.
        val installed = state.options.filter { it.installed }
        state.options = installed + remote.filter { candidate ->
            installed.none { it.id == candidate.id || it.label == candidate.label }
        }
        state.loading = false
    }
    state.install = { option ->
        if (state.installing.isEmpty()) {
            val key = "driver:${option.remoteUrl ?: option.id}"
            state.installing = setOf(key)
            scope.launch {
                try {
                    val id = installAdrenoDriver(context, option)
                    if (id == null) {
                        Toast.makeText(context, "Unable to install ${option.label}. Previous driver kept.", Toast.LENGTH_LONG).show()
                    } else {
                        // Installation may assign an ID different from the registry's display name.
                        state.options = state.options.filterNot {
                            (option.remoteUrl != null && it.remoteUrl == option.remoteUrl) || it.id == id
                        } + DriverOption(id, option.label, true)
                        select(id)
                    }
                } finally {
                    state.installing = emptySet()
                }
            }
        }
    }
    return state
}

/**
 * What "Auto" means for the game's driver in a Linux session: the container's own driver when it names an installed one. With none named the
 * game inherits the driver of the screen renderer ("auto" there is the catalog's choice). Software output has no such renderer: "" (unknown).
 */
internal fun linuxGameAutoDriver(containerDriver: String, installed: Boolean, rendererDriver: String, nativeOutput: Boolean): String = when {
    containerDriver.equals("system", ignoreCase = true) -> "system"
    containerDriver.isNotEmpty() && !containerDriver.equals("auto", ignoreCase = true) && installed -> containerDriver
    !nativeOutput -> ""
    else -> rendererDriver.ifEmpty { "auto" }
}

/**
 * Android AdrenoTools drivers, shared with Wine; Linux's glibc Turnip packages are separate. [autoDriver]: the driver "Auto" stands for in
 * this row (see RendererDriverCatalog.autoLabel). An Adreno's Linux session needs one that imports dma-bufs; elsewhere the row is the game's.
 */
@Composable
internal fun RendererDriverPicker(
    selected: String, state: RendererDriverPickerState, label: String = "Renderer driver", autoDriver: String = "auto",
    onSelected: (String) -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(autoDriver, state.options) {
        state.autoLabel = withContext(Dispatchers.IO) {
            val otherGpu = RendererDriverCatalog.otherGpuEntry(context) != null
            RendererDriverCatalog.autoLabel(context, autoDriver,
                if (otherGpu) RendererDriverCatalog.Use.GAME else RendererDriverCatalog.Use.NATIVE_RENDERER)
        }
    }
    val options = state.options.map { if (it.id == "auto") it.copy(label = state.autoLabel) else it }
    SettingDriverChoice(label, selected, options, state.installing, state.install, {
        if (state.installing.isEmpty()) onSelected(it)
    })
    if (state.loading) Text("Loading available drivers…")
    if (selected == "auto") Text("Chooses an Android driver for your GPU and downloads it when needed.")
}
