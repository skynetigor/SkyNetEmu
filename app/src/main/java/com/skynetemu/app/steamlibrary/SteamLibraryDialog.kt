package com.skynetemu.app.steamlibrary

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.cmod.ui.GamepadNavigation
import com.winlator.cmod.ui.theme.WinZTheme

/** The Steam library screen: the games the signed-in account owns, and the install of one of them (platform, branch) without the Steam client. */
object SteamLibraryDialog {
    @JvmStatic
    fun show(context: Context, onClosed: Runnable? = null) {
        val controller = SteamLibraryController(context)
        val dialog = ComponentDialog(context, com.winlator.cmod.R.style.GameSavesDialog)
        dialog.show()
        val controllerInput = dialog.window?.let(GamepadNavigation::install)
        dialog.setOnDismissListener {
            controllerInput?.close()
            controller.close()
            onClosed?.run()
        }
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            decorView.setBackgroundColor(AndroidColor.TRANSPARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setContentView(ComposeView(context).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setContent { WinZTheme { SteamLibraryPanel(controller, onClose = dialog::dismiss) } }
        })
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        controller.load()
    }
}

private fun size(bytes: Long): String = when {
    bytes <= 0 -> "unknown size"
    bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024))
    else -> "${bytes / (1024 * 1024)} MB"
}

private fun platformName(platform: String) = if (platform == "linux") "Linux" else "Windows"

@Composable
internal fun SteamLibraryPanel(controller: SteamLibraryController, onClose: () -> Unit) {
    var list by remember { mutableStateOf<LibraryListState>(LibraryListState.Loading("Signing in to Steam…")) }
    var install by remember { mutableStateOf<InstallState>(InstallState.Idle) }
    var selected by remember { mutableStateOf<OwnedGame?>(null) }
    DisposableEffect(controller) {
        controller.onList = { list = it }
        controller.onInstall = { install = it }
        onDispose { controller.onList = {}; controller.onInstall = {} }
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp,
            modifier = Modifier.padding(16.dp).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = 560.dp),
        ) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val game = selected
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(game?.name ?: "Your Steam games", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { if (game != null) { selected = null; install = InstallState.Idle; controller.watch(0) } else onClose() }) {
                        Icon(Icons.Outlined.Close, contentDescription = if (game != null) "Back to the list" else "Close")
                    }
                }
                if (game == null) {
                    when (val s = list) {
                        is LibraryListState.Loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.padding(4.dp))
                            Text(s.message)
                        }
                        is LibraryListState.Failed -> {
                            Text(s.message, color = MaterialTheme.colorScheme.error)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = onClose) { Text("Close") }
                                Button(onClick = { controller.load() }) { Text("Try again") }
                            }
                        }
                        is LibraryListState.Ready -> GameList(s.games) { selected = it; install = InstallState.Idle; controller.watch(it.appId) }
                    }
                } else {
                    GamePage(controller, game, install, onInstalled = { list = (list as? LibraryListState.Ready)?.let { r -> LibraryListState.Ready(r.games.map { g -> if (g === game) OwnedGame(g.info, g.platforms, true) else g }) } ?: list })
                }
            }
        }
    }
}

@Composable
private fun GameList(games: List<OwnedGame>, onOpen: (OwnedGame) -> Unit) {
    var query by remember { mutableStateOf("") }
    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val shown = games.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
    if (shown.isEmpty()) Text("No game matches.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
        items(shown, key = { it.appId }) { game ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(game) }.padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(game.name, style = MaterialTheme.typography.bodyLarge)
                    Text(game.platforms.joinToString(" · ") { platformName(it) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (game.installed) Text("Installed", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun GamePage(controller: SteamLibraryController, game: OwnedGame, install: InstallState, onInstalled: () -> Unit) {
    var platform by remember(game) { mutableStateOf(if ("linux" in game.platforms) "linux" else game.platforms.first()) }
    val branches = remember(game, platform) { controller.branches(game, platform) }
    var branch by remember(game, platform) { mutableStateOf(branches.firstOrNull() ?: "public") }
    var menu by remember { mutableStateOf(false) }
    val plan = remember(game, platform, branch, install) { controller.plan(game, platform, branch) }
    LaunchedInstalled(install, onInstalled)
    if (game.platforms.size > 1) {
        Text("Platform", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in game.platforms) FilterChip(selected = platform == p, onClick = { if (install !is InstallState.Running) platform = p }, label = { Text(platformName(p)) })
        }
    }
    Text("Version", style = MaterialTheme.typography.labelLarge)
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = install !is InstallState.Running) { Text(if (branch == "public") "Latest (public)" else branch) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (b in branches) DropdownMenuItem(text = { Text(if (b == "public") "Latest (public)" else b) }, onClick = { branch = b; menu = false })
        }
    }
    when (plan) {
        is SteamInstallRefusal -> if (install !is InstallState.Done) Text(plan.reason, color = MaterialTheme.colorScheme.onSurfaceVariant)
        is SteamInstallPlan -> Text(
            (if (plan.downloadBytes > 0) "Download ${size(plan.downloadBytes)}, " else "") + "${size(plan.installBytes)} on this device (${size(controller.freeBytes())} free).\nInstalls in ${controller.libraryFolder().path}",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    when (install) {
        InstallState.Idle -> Unit
        is InstallState.Running -> {
            val fraction = if (install.total > 0) (install.done.toFloat() / install.total).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text("${install.message} ${size(install.done)} of ${size(install.total)}", style = MaterialTheme.typography.bodySmall)
        }
        is InstallState.Done -> Text("Installed in ${install.folder.name}.", color = MaterialTheme.colorScheme.primary)
        is InstallState.Failed -> Text(install.message, color = MaterialTheme.colorScheme.error)
    }
    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
        if (install is InstallState.Running) TextButton(onClick = { controller.cancelInstall() }) { Text("Cancel") }
        else if (plan is SteamInstallPlan && install !is InstallState.Done) Button(onClick = { controller.install(plan) }) { Text("Install") }
    }
}

@Composable
private fun LaunchedInstalled(install: InstallState, onInstalled: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(install is InstallState.Done) { if (install is InstallState.Done) onInstalled() }
}
