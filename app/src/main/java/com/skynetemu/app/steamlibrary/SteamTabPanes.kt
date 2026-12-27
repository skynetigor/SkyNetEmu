package com.skynetemu.app.steamlibrary

import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.skynetemu.app.steamaccount.CheckState
import com.skynetemu.app.steamaccount.SignInState
import com.skynetemu.app.steamaccount.SteamAccounts
import com.skynetemu.app.steamaccount.SteamSignInPanel

/** The Steam tab when nobody is signed in: Steam's sign-in inside the Library, on its background (the same sign-in as Settings, laid out in the page). */
@Composable
fun SteamSignedOutPane(onUseLegacyClient: (() -> Unit)?) {
    val context = LocalContext.current
    val model = remember { SteamAccounts.newModel(context).also { it.start() } }
    // A signed-in person leaves this pane: the tab sets up and loads the library.
    DisposableEffect(model) {
        // Signed in (a new sign-in, or the stored one confirmed by Steam): the tab sets up and loads. While Steam is still being asked, nothing starts.
        val subscription = model.observe { if (it is SignInState.SignedIn && it.check !is CheckState.Checking) SteamTab.enter(context) }
        onDispose { subscription.close(); model.close() }
    }
    SecureWindow()
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SteamSignInPanel(model, autoFocus = !SteamAccounts.allowScreenshots(context), inline = true, onClose = {})
        }
        if (onUseLegacyClient != null) {
            TextButton(onClick = onUseLegacyClient, modifier = Modifier.padding(bottom = 8.dp)) { Text("Use the Steam client instead") }
        }
    }
}

/** No screenshots or recents picture of a password being typed while the form is on screen (the window flag is lifted when it goes). */
@Composable
private fun SecureWindow() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? android.app.Activity)?.window
        val set = window != null && !SteamAccounts.allowScreenshots(context) && (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0
        if (set) window!!.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (set) window!!.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
private fun CenterCard(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
        }
    }
}

/** First run: the two runtimes are downloaded, with their progress. */
@Composable
fun SteamSetupPane(state: SteamTabState.Setup) {
    val context = LocalContext.current
    CenterCard {
        Text("Setting up Steam", style = MaterialTheme.typography.titleLarge)
        Text("SkyNetEmu downloads the small parts of Valve's Steam client that games need to see your sign-in. This happens once.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.error == null) {
            Text(state.message)
            state.fraction?.let { LinearProgressIndicator(progress = { it.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth()) }
                ?: LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Text(state.message, color = MaterialTheme.colorScheme.error)
            Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { SteamTab.enter(context) }) { Text("Try again") }
        }
    }
}

@Composable
fun SteamLoadingPane(state: SteamTabState.Loading) {
    CenterCard {
        Text("Loading your library", style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text(state.message)
        }
        state.fraction?.let { LinearProgressIndicator(progress = { it.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth()) }
    }
}

@Composable
fun SteamFailedPane(state: SteamTabState.Failed) {
    val context = LocalContext.current
    CenterCard {
        Text("The library could not be loaded", style = MaterialTheme.typography.titleLarge)
        Text(state.message, color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = { SteamTab.enter(context, force = true) }) { Text("Try again") }
    }
}

/** A small line over the list: "Refreshing…" or a note such as "Offline, showing the last list.", with a refresh button. */
@Composable
fun SteamStatusStrip(state: SteamTabState.Ready, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (!state.refreshing && state.note == null) return
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), tonalElevation = 4.dp) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.refreshing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(if (state.refreshing) "  Refreshing your library…" else state.note.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            if (!state.refreshing) IconButton(onClick = { SteamTab.enter(context, force = true) }) { Icon(Icons.Outlined.Refresh, "Refresh") }
        }
    }
}
