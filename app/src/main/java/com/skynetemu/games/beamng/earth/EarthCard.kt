package com.skynetemu.games.beamng.earth

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.skynetemu.app.games.GameFeatureCard
import com.skynetemu.app.games.GameFeatureEnv
import com.skynetemu.core.api.features.Support
import com.winlator.cmod.linux.LinuxRuntimeCatalog
import com.winlator.cmod.linux.LinuxRuntimeInstallTask
import com.winlator.cmod.linux.LinuxRuntimeInstaller
import com.winlator.cmod.ui.settings.SettingMappedChoice
import com.winlator.cmod.ui.settings.SettingToggle
import com.winlator.cmod.ui.settings.SettingsCard
import com.winlator.cmod.ui.settings.SettingsDivider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The BeamNG.Earth part of a shortcut's "Game settings", made from what the editor's host gives a feature's card. */
object EarthCard : GameFeatureCard {
    @Composable
    override fun Content(env: GameFeatureEnv) {
        val read = env.read as? EarthRead
        EarthSettingsCard(
            on = env.enabled,
            cacheGb = EarthRules.cacheGb(env.values),
            support = env.support,
            onChanged = { env.setEnabled(it) },
            onCacheGbChanged = { env.setValue(EarthFeature.EXTRA_CACHE_GB, it.toString()) },
            componentInstalled = read?.installed ?: false,
            onInstalled = { env.refresh() },
            exclusionNote = env.exclusionNote,
        )
    }
}

/**
 * The BeamNG.Earth part of a shortcut's "Game settings": the switch (turning it on with no server downloaded offers the download first), the
 * map cache size, and the honest text about what it costs. [support] is null while the editor is still checking the game.
 */
@Composable
private fun EarthSettingsCard(
    on: Boolean,
    cacheGb: Int,
    support: Support?,
    onChanged: (Boolean) -> Unit,
    onCacheGbChanged: (Int) -> Unit,
    /** Whether the server component is installed; the dialog's success calls [onInstalled] so the editor reads it again. */
    componentInstalled: Boolean,
    onInstalled: () -> Unit,
    /** The sentence that says turning this switch on turns another feature off; empty when none is on. */
    exclusionNote: String = "",
) {
    var offerDownload by remember { mutableStateOf(false) }
    val available = support is Support.Supported
    SettingsCard {
        SettingToggle(
            EarthFeature.title, on,
            // A switch that is on can always be turned off, also when the device or the game changed under it.
            enabled = available || on,
            description = when (support) {
                null -> "Checking the game..."
                Support.Supported -> EarthFeature.description + (if (exclusionNote.isEmpty()) "" else " $exclusionNote")
                is Support.Unsupported -> support.reason
            },
        ) { wanted ->
            if (wanted && !componentInstalled) offerDownload = true else onChanged(wanted)
        }
        SettingsDivider()
        SettingMappedChoice(
            "BeamNG.Earth map cache",
            cacheGb.toString(),
            LinkedHashMap<String, String>().apply { EarthRules.CACHE_CHOICES.forEach { put(it.toString(), "$it GB") } },
        ) { onCacheGbChanged(it.toIntOrNull() ?: EarthRules.DEFAULT_CACHE_GB) }
    }
    Text(
        "Needs the internet: the map is downloaded while you drive, and the first visit to a place takes minutes. The world server uses about " +
            "3 to 4 GB of RAM beside the game and a lot of processor time, so the game runs slower than usual. The map cache is kept on this device " +
            "up to the size above. In the game choose Freeroam, then BeamNG.Earth. The server is the open-source BeamNG.Earth project; usage " +
            "statistics are always off. BeamNG.Earth and BeamMP cannot run together yet. Turning BeamNG.Earth off removes its mod from the game's " +
            "mods folder at the next start (the downloaded server and the map cache stay); turning it on installs the mod again.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (offerDownload)
        EarthDownloadDialog(
            onDismiss = { offerDownload = false },
            onInstalled = { offerDownload = false; onInstalled(); onChanged(true) },
        )
}

private sealed interface Download {
    object Checking : Download
    class Offer(val entry: LinuxRuntimeCatalog.Entry) : Download
    class Running(val label: String, val percent: Int) : Download
    class Failed(val message: String) : Download
}

/**
 * The download modal: says what is downloaded and what happens to the game, downloads the server from the component registry (progress,
 * cancel, a readable error) and checks it before it is unpacked. The install itself is the app's one Linux package install
 * ([LinuxRuntimeInstallTask]); it survives the screen being left.
 */
@Composable
private fun EarthDownloadDialog(onDismiss: () -> Unit, onInstalled: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<Download>(Download.Checking) }

    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.IO) {
            if (LinuxRuntimeInstallTask.runningId() != null) return@withContext Download.Running("Downloading", LinuxRuntimeInstallTask.percent())
            val entries = EarthServerStore.catalog(context)
            val entry = EarthServerStore.newest(entries)
            when {
                entries == null -> Download.Failed("The component registry could not be read. Check the internet connection and try again.")
                entry == null -> Download.Failed("BeamNG.Earth is not in the component registry yet, so there is nothing to download.")
                else -> Download.Offer(entry)
            }
        }
    }
    DisposableEffect(Unit) {
        LinuxRuntimeInstallTask.setListener(object : LinuxRuntimeInstallTask.Listener {
            override fun onProgress(id: String, phase: LinuxRuntimeInstaller.Phase, percent: Int) {
                state = Download.Running(
                    when (phase) {
                        LinuxRuntimeInstaller.Phase.DOWNLOAD -> "Downloading"
                        LinuxRuntimeInstaller.Phase.VERIFY -> "Checking"
                        LinuxRuntimeInstaller.Phase.EXTRACT -> "Unpacking"
                    }, percent,
                )
            }

            override fun onFinished(id: String, error: String?) {
                when {
                    error == null -> onInstalled()
                    error == LinuxRuntimeInstaller.CANCELLED -> onDismiss()
                    else -> state = Download.Failed(error)
                }
            }
        })
        onDispose { LinuxRuntimeInstallTask.setListener(null) }
    }

    val current = state
    AlertDialog(
        onDismissRequest = { if (current !is Download.Running) onDismiss() },
        title = { Text(if (current is Download.Failed) "BeamNG.Earth could not be downloaded" else "Download BeamNG.Earth?") },
        text = {
            Column {
                when (current) {
                    Download.Checking -> Text("Reading the component registry...")
                    is Download.Offer -> Text(
                        "BeamNG.Earth needs its world server (${current.entry.version}, about ${(current.entry.size + 524_288) / 1_048_576} MB). " +
                            "It is downloaded once and kept inside this app; every BeamNG shortcut can use it. The BeamNG.Earth level is " +
                            "added to the game's user folder the first time the game starts, like a mod (BeamMP's mod is added the same way), " +
                            "and the game's other settings are not changed. After the download the switch turns on for this shortcut; your " +
                            "other shortcuts keep their own settings.\n\nIt needs a good connection and about 1 GB of free storage for the " +
                            "download and the unpacked server, plus the map cache.",
                    )
                    is Download.Running -> {
                        Text("${current.label}... ${current.percent}%")
                        LinearProgressIndicator(
                            progress = { current.percent / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                    is Download.Failed -> Text(current.message)
                }
            }
        },
        confirmButton = {
            if (current is Download.Offer)
                TextButton(onClick = {
                    if (!LinuxRuntimeInstallTask.start(context, current.entry)) state = Download.Failed("Another download is running. Try again when it has finished.")
                    else state = Download.Running("Downloading", 0)
                }) { Text("Download and turn on") }
            else if (current is Download.Failed)
                TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            if (current is Download.Running) TextButton(onClick = { LinuxRuntimeInstallTask.cancel() }) { Text("Cancel") }
            else if (current is Download.Offer || current is Download.Checking) TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
