package com.winlator.cmod.ui.library

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.skynetemu.app.downloads.DownloadFormat
import com.skynetemu.app.platform.AppPlatforms
import com.skynetemu.app.setup.EnvironmentKind
import com.skynetemu.app.setup.WindowsRuntime
import com.winlator.cmod.R
import com.winlator.cmod.XServerDisplayActivity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.EnvironmentProvider
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.linux.LinuxContainerInfo
import com.winlator.cmod.ui.settings.ContainersSettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** A desktop as the pane shows it: an environment the user made (the app's own, hidden ones are not desktops). */
internal class DesktopInfo(val id: Int, val name: String, val linux: Boolean, val runner: String, val sizeBytes: Long, val games: Int, val steamGames: List<String> = emptyList())

internal object Desktops {
    /** A desktop is an environment the user made: not one the app made for its games, and not the Steam container. */
    fun isDesktop(container: Container): Boolean =
        container.getExtra(EnvironmentProvider.EXTRA_AUTO_CREATED) != "1" && !AppPlatforms.steam().containers().isManaged(container)

    fun emulatorName(kind: EnvironmentKind) = when (kind) {
        EnvironmentKind.WINDOWS_X86_64 -> "Box64"
        EnvironmentKind.WINDOWS_ARM64EC -> "FEX"
        else -> "native ARM64"
    }

    /** Reads the desktops (size on disk too: call off the main thread). */
    fun load(context: Context): List<DesktopInfo> {
        val manager = ContainerManager(context)
        val contents = ContentsManager(context).apply { syncContents() }
        val shortcuts = manager.loadShortcuts().filterNotNull()
        return manager.containers.filter(::isDesktop).map { c ->
            val runner = if (c.isLinux) "Linux · " + LinuxContainerInfo.summary(context, c, " · ")
            else "Windows · ${c.wineVersion} · " + emulatorName(WindowsRuntime.kindOf(c, WineInfo.fromIdentifier(context, contents, c.wineVersion)))
            DesktopInfo(c.id, c.name, c.isLinux, runner, directorySize(c.rootDir), shortcuts.count { it.container.id == c.id },
                shortcuts.filter { it.container.id == c.id && com.skynetemu.app.steamlibrary.SteamGameShortcuts.appId(it) != 0L }.map { it.name })
        }
    }

    /** The size of a folder without following links (the shared save folders are not counted here). */
    private fun directorySize(root: File): Long {
        var total = 0L
        Files.walk(root.toPath()).use { stream ->
            for (path in stream.iterator()) {
                if (!Files.isSymbolicLink(path) && Files.isRegularFile(path)) total += try { Files.size(path) } catch (e: Exception) { 0L }
            }
        }
        return total
    }

    fun open(context: Context, id: Int) {
        val container = ContainerManager(context).getContainerById(id) ?: return
        context.startActivity(Intent(context, XServerDisplayActivity::class.java).putExtra("container_id", id))
    }

    fun settings(context: Context, id: Int) {
        context.startActivity(Intent(context, ContainersSettingsActivity::class.java).putExtra(ContainersSettingsActivity.EXTRA_EDIT_CONTAINER, id))
    }
}

/** The Desktops filter of the Library: the user's own Windows and Linux environments, where installers, unpacking and tools can be used. */
@Composable
internal fun DesktopsPane() {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<DesktopInfo?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) revision++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val desktops by produceState<List<DesktopInfo>?>(null, revision) { value = withContext(Dispatchers.IO) { Desktops.load(context) } }
    val list = desktops
    LazyVerticalGrid(
        GridCells.Adaptive(330.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (list != null && list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "A desktop is an isolated Windows or Linux system (what other apps call a container). Use one to install a game with its own installer, unpack files, or run tools. " +
                    "Games you add or install from Steam do not need one: the app gives them an environment by itself.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            Surface(
                Modifier.fillMaxWidth().height(132.dp).clickable { adding = true }, shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(34.dp))
                    Spacer(Modifier.height(6.dp))
                    Text("Add desktop", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (list == null) item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        items(list.orEmpty(), key = { it.id }) { d ->
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(Modifier.size(48.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Box(contentAlignment = Alignment.Center) { SystemLogo(d.linux, Modifier.size(28.dp)) }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(d.runner, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(DownloadFormat.size(d.sizeBytes) + if (d.games > 0) " · ${d.games} program" + (if (d.games == 1) "" else "s") else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Button(onClick = { Desktops.open(context, d.id) }, modifier = Modifier.weight(1f)) { Text("Open") }
                        OutlinedButton(onClick = { Desktops.settings(context, d.id) }, modifier = Modifier.weight(1f)) { Text("Settings") }
                        TextButton(onClick = { removing = d }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    removing?.let { d ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete ${d.name}?") },
            text = {
                Text(
                    (if (d.games > 0) "Its ${d.games} program shortcut" + (if (d.games == 1) "" else "s") + " and everything installed in it are deleted. " else "Everything installed in it is deleted. ") +
                        "Game saves kept in the shared save folder stay." +
                        // The game itself is in the Steam library; only how it runs here is gone, and it is made again when it is played.
                        if (d.steamGames.isEmpty()) "" else " The settings of ${d.steamGames.joinToString(", ")} here are lost; the game files stay."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    val manager = ContainerManager(context)
                    manager.getContainerById(d.id)?.let { c -> manager.removeContainerAsync(c) { revision++ } }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }
    if (adding) AddDesktopDialog(
        onDismiss = { adding = false },
        onChoose = { linux ->
            adding = false
            // The same screens that make a container: build, emulator, graphics and the rest are chosen there.
            context.startActivity(
                Intent(context, ContainersSettingsActivity::class.java)
                    .putExtra(ContainersSettingsActivity.EXTRA_START, if (linux) "linux_desktop" else "windows")
                    .putExtra(ContainersSettingsActivity.EXTRA_FINISH_WHEN_DONE, true)
            )
        }
    )
}

/** The first step of making a desktop: which system it is. The settings screen of that kind follows. */
@Composable
private fun AddDesktopDialog(onDismiss: () -> Unit, onChoose: (linux: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add desktop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Choose the kind of system. Next you set it up: Wine or Proton build, emulator, graphics and the rest.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChoiceRow(false, "Windows", "Runs Windows programs with Wine or Proton, through Box64 or FEX.") { onChoose(false) }
                ChoiceRow(true, "Linux", "Its own Linux system with its own home folder, apart from the one Steam and Linux games share.") { onChoose(true) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** The penguin for Linux, the window for Windows: the logos of the game tiles, in their own colours. */
@Composable
private fun SystemLogo(linux: Boolean, modifier: Modifier) {
    Icon(
        painterResource(if (linux) R.drawable.library_os_linux else R.drawable.library_os_windows),
        stringResource(if (linux) R.string.library_os_linux else R.string.library_os_windows),
        modifier, tint = Color.Unspecified
    )
}

@Composable
private fun ChoiceRow(linux: Boolean, title: String, text: String, onClick: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            SystemLogo(linux, Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
