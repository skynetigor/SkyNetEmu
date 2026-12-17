package com.winlator.cmod.ui.settings

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxRuntimeCatalog
import com.winlator.cmod.linux.LinuxRuntimeInstallTask
import com.winlator.cmod.linux.LinuxRuntimeInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The x86 emulators of Linux containers (Cross86, FEX, Box64): the builds installed and the builds the catalog offers, to download or
 * remove from the Components screen. It uses the app's one Linux install task, as the build dropdowns of the editors do, so a download
 * started here shows there and the other way round.
 */
@Composable
fun LinuxEmulatorsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var installed by remember { mutableStateOf<List<LinuxEmulator.Installed>>(emptyList()) }
    var catalog by remember { mutableStateOf<List<LinuxRuntimeCatalog.Entry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(LinuxRuntimeInstallTask.runningId()) }
    var phase by remember { mutableStateOf(LinuxRuntimeInstaller.Phase.DOWNLOAD) }
    var percent by remember { mutableIntStateOf(0) }

    LaunchedEffect(tick) {
        installed = withContext(Dispatchers.IO) { LinuxEmulator.list(context) }
        val remote = withContext(Dispatchers.IO) { LinuxRuntimeCatalog.fetchEmulators() }
        failed = remote == null
        catalog = remote.orEmpty()
    }
    // Follows the shared install: its progress, and the end of it (the lists are read again then).
    LaunchedEffect(Unit) {
        var was = LinuxRuntimeInstallTask.runningId()
        while (true) {
            delay(400)
            val id = LinuxRuntimeInstallTask.runningId()
            running = id
            if (id != null) {
                phase = LinuxRuntimeInstallTask.phase()
                percent = LinuxRuntimeInstallTask.percent()
            }
            if (was != null && id == null) {
                LinuxRuntimeInstallTask.lastError()?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                tick++
            }
            was = id
        }
    }

    val installedIds = installed.map { it.id }.toSet()
    val offered = catalog.orEmpty().filter { it.id !in installedIds }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "x86 emulators for Linux games. Cross86 and FEX need an x86-64 root filesystem (Linux Root Filesystem); " +
                "every emulator is chosen per container or shortcut.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        if (catalog == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) TextButton(onClick = { tick++ }) { Text("Unable to load the list of builds. Retry") }
        for (build in installed) {
            val user = remember(build.id, tick) { LinuxEmulator.containerUsing(context, build.id) }
            EmulatorRow(
                title = build.name,
                subtitle = (LinuxEmulatorLabels[build.emulator] ?: build.emulator) + if (user != null) " • used by $user" else "",
                progress = null,
                action = "Delete",
                enabled = running == null && user == null
            ) {
                if (!LinuxEmulator.remove(context, build.id)) Toast.makeText(context, "Cannot remove ${build.name}", Toast.LENGTH_LONG).show()
                tick++
            }
        }
        for (entry in offered) {
            val busy = running == entry.id
            EmulatorRow(
                title = entry.name,
                subtitle = (LinuxEmulatorLabels[entry.emulator] ?: entry.emulator) + " • " + size(entry.size) +
                    if (entry.channel == "prerelease") " • experimental" else "",
                progress = if (busy) percent else null,
                busyLabel = if (busy) when (phase) {
                    LinuxRuntimeInstaller.Phase.DOWNLOAD -> "downloading $percent%"
                    LinuxRuntimeInstaller.Phase.VERIFY -> "checking $percent%"
                    LinuxRuntimeInstaller.Phase.EXTRACT -> "unpacking $percent%"
                } else null,
                action = "Download",
                enabled = running == null
            ) {
                if (!LinuxRuntimeInstallTask.start(context, entry))
                    Toast.makeText(context, "Another Linux component is being installed. Try again when it finishes.", Toast.LENGTH_LONG).show()
                running = LinuxRuntimeInstallTask.runningId()
            }
        }
        if (catalog != null && installed.isEmpty() && offered.isEmpty() && !failed) Text("No Linux emulators are offered.")
        if (running != null) OutlinedButton(onClick = { LinuxRuntimeInstallTask.cancel() }) { Text("Cancel") }
    }
}

private val LinuxEmulatorLabels = mapOf(
    LinuxEmulator.CROSS86 to "Cross86", LinuxEmulator.FEX to "FEX", LinuxEmulator.BOX64 to "Box64",
)

@Composable
private fun EmulatorRow(
    title: String,
    subtitle: String,
    progress: Int?,
    action: String,
    enabled: Boolean,
    busyLabel: String? = null,
    onClick: () -> Unit
) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(busyLabel ?: subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.width(8.dp))
                if (progress == null) OutlinedButton(onClick = onClick, enabled = enabled) { Text(action) }
            }
            if (progress != null) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { progress.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun size(bytes: Long): String =
    if (bytes >= 1L shl 30) "%.1f GB".format(bytes / 1073741824.0) else "${(bytes + 524288) shr 20} MB"
