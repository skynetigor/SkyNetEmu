package com.winlator.cmod.ui.library

import android.content.Context
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.winlator.cmod.XServerDisplayActivity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerImporter
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.EnvironmentProvider
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.ExecutableKind
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.linux.LinuxContainerInfo
import com.winlator.cmod.ui.addgame.StandardContainer
import com.winlator.cmod.ui.addgame.StandardLinuxContainer
import com.winlator.cmod.ui.settings.ContainersSettingsActivity
import com.winlator.cmod.ui.settings.WineRuntimeOption
import com.winlator.cmod.ui.settings.installWineRuntimeComponent
import com.winlator.cmod.ui.settings.loadWineRuntimeOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** A desktop as the pane shows it: an environment the user made (the app's own, hidden ones are not desktops). */
internal class DesktopInfo(val id: Int, val name: String, val linux: Boolean, val runner: String, val sizeBytes: Long, val games: Int)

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
            DesktopInfo(c.id, c.name, c.isLinux, runner, directorySize(c.rootDir), shortcuts.count { it.container.id == c.id })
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

    fun uniqueName(manager: ContainerManager, base: String): String {
        val taken = manager.containers.map { it.name }.toSet()
        if (base !in taken) return base
        var n = 2
        while ("$base $n" in taken) n++
        return "$base $n"
    }
}

/** The Desktops filter of the Library: the user's own Windows and Linux environments, where installers, unpacking and tools can be used. */
@Composable
internal fun DesktopsPane() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<DesktopInfo?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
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
                            Box(contentAlignment = Alignment.Center) { Icon(if (d.linux) Icons.Outlined.Terminal else Icons.Outlined.DesktopWindows, null, Modifier.size(26.dp)) }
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
                        "Game saves kept in the shared save folder stay."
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
        onCreate = { linux, name, option ->
            adding = false
            scope.launch {
                working = "Making the desktop…"
                val error = withContext(Dispatchers.IO) { makeDesktop(context, linux, name, option) { working = it } }
                working = null
                if (error != null) Toast.makeText(context, error, Toast.LENGTH_LONG).show() else revision++
            }
        }
    )
    working?.let {
        AlertDialog(
            onDismissRequest = {}, title = { Text("New desktop") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) } },
            confirmButton = {}
        )
    }
}

/** Makes the environment; the error text, or null when it was made. Call off the main thread. */
private fun makeDesktop(context: Context, linux: Boolean, name: String, option: WineRuntimeOption?, say: (String) -> Unit): String? {
    val error = try {
        makeDesktopNow(context, linux, name, option, say)
    } catch (e: Exception) {
        android.util.Log.w("Desktops", "Making the desktop failed", e)
        e.message ?: e.javaClass.simpleName
    }
    android.util.Log.i("Desktops", "Desktop '$name' (${if (linux) "Linux" else "Windows"}): " + (error ?: "made"))
    return error
}

private fun makeDesktopNow(context: Context, linux: Boolean, name: String, option: WineRuntimeOption?, say: (String) -> Unit): String? {
    val manager = ContainerManager(context)
    val contents = ContentsManager(context).apply { syncContents() }
    val finalName = Desktops.uniqueName(manager, name.trim().ifEmpty { if (linux) "Linux desktop" else "Windows desktop" })
    if (linux) {
        val warnings = mutableListOf<String>()
        val container = StandardLinuxContainer.ensure(context, manager, contents, ExecutableKind.LINUX_X64,
            ContainerImporter.Progress { text -> say(text) }, warnings, desktopName = finalName)
        return if (container == null) warnings.joinToString("\n").ifEmpty { "The Linux desktop could not be made." } else null
    }
    val chosen = option ?: return "No Wine or Proton build was chosen."
    var build = chosen.id
    if (!chosen.installed) {
        say("Downloading ${chosen.label}…")
        build = kotlinx.coroutines.runBlocking { installWineRuntimeComponent(context, chosen) } ?: return "Could not install ${chosen.label}."
    }
    say("Making the desktop…")
    val kinds = WindowsRuntime.kindsOf(WineInfo.fromIdentifier(context, contents, build))
    val kind = WindowsRuntime.desktopKind(kinds) ?: return "${chosen.label} is not usable here."
    val container = StandardContainer.ensure(context, manager, contents, StandardContainer.Mode.of(kind)!!, runtimeOverride = build, desktopName = finalName)
    return if (container == null) "The Windows desktop could not be made." else null
}

@Composable
private fun AddDesktopDialog(onDismiss: () -> Unit, onCreate: (linux: Boolean, name: String, option: WineRuntimeOption?) -> Unit) {
    val context = LocalContext.current
    var linux by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val options by produceState<List<Pair<WineRuntimeOption, String>>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            val contents = ContentsManager(context).apply { syncContents() }
            loadWineRuntimeOptions(context).mapNotNull { o ->
                val kinds = if (o.installed) WindowsRuntime.kindsOf(WineInfo.fromIdentifier(context, contents, o.id)) else WindowsRuntime.guessKinds(o.id)
                val kind = WindowsRuntime.desktopKind(kinds) ?: return@mapNotNull null
                o to (o.label + " · " + Desktops.emulatorName(kind) + if (o.installed) "" else " · download")
            }
        }
    }
    var chosen by remember { mutableStateOf<WineRuntimeOption?>(null) }
    var menu by remember { mutableStateOf(false) }
    val shown = chosen ?: options.firstOrNull { it.first.installed }?.first ?: options.firstOrNull()?.first
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add desktop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !linux, onClick = { linux = false }, label = { Text("Windows") })
                    FilterChip(selected = linux, onClick = { linux = true }, label = { Text("Linux") })
                }
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") },
                    placeholder = { Text(if (linux) "Linux desktop" else "Windows desktop") }, modifier = Modifier.fillMaxWidth())
                if (!linux) {
                    Box {
                        OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(options.firstOrNull { it.first.id == shown?.id }?.second ?: "Proton / Wine", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Outlined.KeyboardArrowDown, null)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            options.forEach { (option, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { chosen = option; menu = false }) }
                        }
                    }
                    Text("The kind of Windows desktop (Box64 or FEX) comes with the build and cannot change later; the build can.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("A Linux desktop is its own Linux system with its own home folder, apart from the one Steam and Linux games share. It runs x86-64 programs through Box64.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(enabled = linux || shown != null, onClick = { onCreate(linux, name, if (linux) null else shown) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
