package com.winlator.cmod.ui.settings

import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxRuntimeCatalog
import com.winlator.cmod.linux.LinuxRuntimeInstallTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LinuxEmulatorBuildPickerState {
    var options by mutableStateOf<List<DriverOption>>(emptyList())
    var installing by mutableStateOf<Set<String>>(emptySet())
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)
    var retry by mutableIntStateOf(0)
    var install: (DriverOption) -> Unit = {}
}

/**
 * The builds of one x86 emulator ([LinuxEmulator.FEX], [LinuxEmulator.BOX64] or [LinuxEmulator.CROSS86]) for a build dropdown: the installed ones, and the ones the
 * catalog has that are not installed yet. Choosing a missing one installs it through the shared checksum-verifying Linux task and selects
 * it only after it is installed (the same way as the Turnip drivers, see [rememberLinuxDriverPicker]).
 *
 * @param withDefault whether the list starts with "Whichever is installed" (an empty id), as a shortcut's list does
 * @param refresh changes whenever the caller installed something else (its tick), to read the installed builds again
 * @param onInstalled called with the id of a build the picker installed; the caller selects it and reads its installed list again
 */
@Composable
internal fun rememberLinuxEmulatorBuildPicker(
    emulator: String,
    selected: String,
    withDefault: Boolean,
    refresh: Int,
    onInstalled: (String) -> Unit
): LinuxEmulatorBuildPickerState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(emulator) {
        // Until the catalog answers, the list is what is installed.
        LinuxEmulatorBuildPickerState().also { first ->
            first.options = (if (withDefault) listOf(DriverOption("", "Whichever is installed", true)) else emptyList()) +
                LinuxEmulator.list(context, emulator).map { DriverOption(it.id, it.name, true) }
        }
    }
    val installedCallback by rememberUpdatedState(onInstalled)
    var catalog by remember(emulator) { mutableStateOf<List<LinuxRuntimeCatalog.Entry>>(emptyList()) }
    LaunchedEffect(emulator, state.retry, refresh) {
        // "None" (or a choice this does not know) has no builds: no catalog request for it.
        if (emulator != LinuxEmulator.FEX && emulator != LinuxEmulator.BOX64 && emulator != LinuxEmulator.CROSS86) { state.loading = false; return@LaunchedEffect }
        state.loading = true
        val installed = withContext(Dispatchers.IO) { LinuxEmulator.list(context, emulator) }
        val remote = withContext(Dispatchers.IO) { LinuxRuntimeCatalog.fetchEmulators() }
        catalog = remote.orEmpty().filter { it.emulator == emulator }
        val options = mutableListOf<DriverOption>()
        if (withDefault) options += DriverOption("", "Whichever is installed", true)
        options += installed.map { DriverOption(it.id, it.name, true) }
        // Keep installs that completed while the catalog request was in flight.
        options += state.options.filter { it.installed && it.id.isNotEmpty() && options.none { known -> known.id == it.id } }
        options += catalog.filter { entry -> options.none { it.id == entry.id } }.map {
            val label = it.name + if (it.channel == "prerelease" && !it.name.contains("experimental", true)) " (experimental)" else ""
            DriverOption(it.id, label, false, it.url)
        }
        if (selected.isNotEmpty() && options.none { it.id == selected })
            options += DriverOption(selected, "$selected (not installed)", false)
        state.options = options
        // A catalog that cannot be read is no failure while a build is installed: the list still works.
        state.failed = remote == null
        state.loading = false
    }
    state.install = install@{ option ->
        if (state.installing.isNotEmpty()) return@install
        val entry = catalog.firstOrNull { it.id == option.id } ?: return@install
        if (!LinuxRuntimeInstallTask.start(context, entry)) {
            Toast.makeText(context, "Another Linux component is being installed. Try again when it finishes.", Toast.LENGTH_LONG).show()
            return@install
        }
        state.installing = setOf("build:${option.remoteUrl ?: option.id}")
        scope.launch {
            try {
                // Do not replace the shared task's listener: other screens may be observing it.
                while (LinuxRuntimeInstallTask.runningId() != null) delay(200)
                val done = withContext(Dispatchers.IO) { LinuxEmulator.isInstalled(context, entry.id) }
                if (done) {
                    state.options = state.options.filterNot { it.id == entry.id } + DriverOption(entry.id, entry.name, true)
                    installedCallback(entry.id)
                } else {
                    Toast.makeText(
                        context,
                        LinuxRuntimeInstallTask.lastError() ?: "${entry.name} could not be installed. The previous build is kept.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                state.installing = emptySet()
            }
        }
    }
    return state
}

/** The build dropdown: installed builds select at once, the others download first (see [rememberLinuxEmulatorBuildPicker]). */
@Composable
internal fun LinuxEmulatorBuildPicker(
    label: String,
    selected: String,
    state: LinuxEmulatorBuildPickerState,
    onSelected: (String) -> Unit
) {
    SettingDownloadChoice(label, selected, state.options, state.installing, state.install, "builds", "build") {
        if (state.installing.isEmpty()) onSelected(it)
    }
    if (state.loading && state.options.none { !it.installed }) Text("Loading builds…")
    if (state.failed) TextButton(onClick = { state.retry++ }) { Text("Unable to load the list of builds. Retry") }
}
