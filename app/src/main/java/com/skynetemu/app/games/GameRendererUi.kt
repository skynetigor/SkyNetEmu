package com.skynetemu.app.games

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.ui.GamepadNavigation
import com.winlator.cmod.ui.settings.SettingsCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The renderer of one shortcut on a screen: what is chosen, and the choosing. */
class GameRendererState internal constructor(
    private val context: Context, private val scope: CoroutineScope, private val shortcut: () -> Shortcut?, private val onChanged: () -> Unit,
) {
    var options by mutableStateOf<RendererOptions?>(null)
        private set
    internal var asking by mutableStateOf<RendererOptions.Option?>(null)
    internal var busy by mutableStateOf(false)
        private set
    internal var failure by mutableStateOf<String?>(null)

    internal suspend fun read() {
        options = withContext(Dispatchers.IO) { shortcut()?.let { GameRendererHost.options(context, it) } }
    }

    /** Null is Auto. A choice with something to download asks first. */
    internal fun pick(option: RendererOptions.Option?) {
        if (option != null && option.download > 0) asking = option else use(option)
    }

    internal fun use(option: RendererOptions.Option?) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { shortcut()?.let { GameRendererHost.choose(context, it, option) } }
                onChanged()
            } catch (e: IOException) {
                failure = e.message ?: "The files could not be saved."
            } finally {
                busy = false
                asking = null
            }
            read()
        }
    }
}

/**
 * The renderer choice of a shortcut. [shortcut] gives the one to read and change (called off the UI thread). It is read again when [key] changes and when the
 * screen gets the focus back: its settings may have been open in between.
 */
@Composable
fun rememberGameRenderer(key: Any?, onChanged: () -> Unit = {}, shortcut: () -> Shortcut?): GameRendererState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(key) { GameRendererState(context, scope, shortcut, onChanged) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(state, focused) { if (focused || state.options == null) state.read() }
    return state
}

/** Rounded up: a download is never said to be smaller than it is. */
private fun megabytes(bytes: Long) = "${(bytes + (1L shl 20) - 1) shr 20} MB"

@Composable
private fun RendererMenu(state: GameRendererState, options: RendererOptions, open: Boolean, onClose: () -> Unit) {
    @Composable
    fun Entry(name: String, note: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) = DropdownMenuItem(
        text = {
            Column {
                Text(name)
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingIcon = if (selected) ({ Icon(Icons.Outlined.Check, "Chosen") }) else null,
        enabled = enabled, onClick = { onClose(); onClick() },
    )
    DropdownMenu(open, onDismissRequest = onClose, modifier = Modifier.widthIn(min = 260.dp, max = 420.dp)) {
        GamepadNavigation.Bind()
        Entry("Auto (${options.autoName})", null, options.choice !is RendererChoice.Chosen, true) { state.pick(null) }
        for (option in options.options) Entry(
            option.renderer.name,
            option.impossible ?: when {
                option.missing.isEmpty() -> null
                option.download > 0 -> "Needs a small download: ${megabytes(option.download)}"
                else -> "Turns on " + option.missing.joinToString(" and ") { it.what }
            },
            options.choice == RendererChoice.Chosen(option.renderer.id), option.impossible == null,
        ) { state.pick(option) }
    }
}

@Composable
private fun RendererDialogs(state: GameRendererState) {
    state.asking?.let { option ->
        AlertDialog(
            onDismissRequest = { if (!state.busy) state.asking = null },
            title = { Text("Use ${option.renderer.name}?") },
            text = {
                GamepadNavigation.Bind()
                if (state.busy) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp); Spacer(Modifier.size(12.dp)); Text("Downloading…")
                } else Text(
                    "${option.renderer.name} needs " + option.missing.joinToString(" and ") { it.what + if (it.download > 0) " (${megabytes(it.download)})" else "" } +
                        ". The app downloads it once and sets it up for this game.")
            },
            confirmButton = { TextButton(onClick = { state.use(option) }, enabled = !state.busy) { Text("Download and use") } },
            dismissButton = { TextButton(onClick = { state.asking = null }, enabled = !state.busy) { Text("Cancel") } },
        )
    }
    state.failure?.let { message ->
        AlertDialog(
            onDismissRequest = { state.failure = null }, title = { Text("The renderer was not changed") },
            text = { GamepadNavigation.Bind(); Text(message) }, confirmButton = { TextButton(onClick = { state.failure = null }) { Text("Close") } },
        )
    }
}

/** The button beside a game's Play; nothing for a game with nothing to choose. */
@Composable
fun GameRendererButton(state: GameRendererState, modifier: Modifier = Modifier) {
    val options = state.options ?: return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = !state.busy) {
            Text("Renderer: ${options.currentName}")
            Icon(Icons.Outlined.KeyboardArrowDown, null)
        }
        RendererMenu(state, options, open) { open = false }
    }
    RendererDialogs(state)
}

/** The row in a game's settings, with what an argument the game does not know means. */
@Composable
fun GameRendererCard(state: GameRendererState) {
    val options = state.options ?: return
    var open by remember { mutableStateOf(false) }
    SettingsCard {
        Box(Modifier.fillMaxWidth()) {
            Surface(onClick = { open = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth(), color = Color.Transparent) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Renderer", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(options.currentName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    }
                    Icon(Icons.Outlined.KeyboardArrowDown, null)
                }
            }
            RendererMenu(state, options, open) { open = false }
        }
    }
    (options.choice as? RendererChoice.Invalid)?.let {
        Text("\"${it.text}\" in Exec Arguments is not a renderer of this game, so Auto is used.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    RendererDialogs(state)
}
