package com.skynetemu.app.steamlibrary

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.skynetemu.app.steamaccount.CheckState
import com.skynetemu.app.steamaccount.RuntimeRows
import com.skynetemu.app.steamaccount.SignInState
import com.skynetemu.app.steamaccount.SteamAccounts
import com.skynetemu.app.steamaccount.SteamSignInPanel
import com.winlator.cmod.linux.SteamPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun size(bytes: Long): String = if (bytes >= 1024L * 1024 * 1024) "%.1f GB".format(bytes / (1024.0 * 1024 * 1024)) else "${bytes / (1024 * 1024)} MB"

/** What the app's own Steam library holds: the games it installed and the room they take. */
private class LibraryStats(val games: List<InstalledSteamGame>, val bytes: Long, val free: Long)

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Settings > Steam, as a page of Settings (not a dialog): the account (sign in, details, sign out), the games the app installed and where, the two runtimes, and
 * deleting all of the app's games. Signed out it shows the same sign-in as the Steam tab of the Library.
 */
@Composable
fun SteamSettingsPage() {
    val context = LocalContext.current
    val model = remember { SteamAccounts.newModel(context).also { it.start() } }
    var state by remember { mutableStateOf(model.state) }
    DisposableEffect(model) {
        val subscription = model.observe { state = it }
        onDispose { subscription.close(); model.close() }
    }
    when (val s = state) {
        is SignInState.SignedIn -> {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Text(s.account.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(s.account, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val steamId = remember { SteamAccounts.account(context)?.steamId ?: 0L }
                        Hint("Signed in on this device" + if (steamId != 0L) " · Steam ID $steamId" else "")
                    }
                }
                when (val check = s.check) {
                    CheckState.Checking -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("Checking the session…")
                    }
                    is CheckState.Valid -> Text("Session checked ${relative(check.atMillis)} ✓")
                    CheckState.Offline -> Hint("Could not reach Steam to check the session. You stay signed in.")
                    CheckState.Unknown -> Hint("The session could not be checked just now.")
                }
                Hint("Your password is not stored here. Steam lets an account play on one device at a time: a game started online stops the one running on another device of yours. Offline mode in the game's settings (General) avoids that.")
                if (s.busy) Text("Signing out…")
                OutlinedButton(onClick = { model.requestSignOut() }, enabled = !s.busy) { Text("Sign out") }
            }
            if (s.confirmingSignOut) {
                AlertDialog(
                    onDismissRequest = { model.dismissSignOut() },
                    title = { Text("Sign out of Steam?") },
                    text = { Text("This signs you out on this device and ends the session with Steam. Downloaded games stay.") },
                    confirmButton = { TextButton(onClick = { model.confirmSignOut() }) { Text("Sign out") } },
                    dismissButton = { TextButton(onClick = { model.dismissSignOut() }) { Text("Cancel") } },
                )
            }
            GamesCard()
            Card {
                Title("Steam for games")
                RuntimeRows()
            }
        }
        else -> SteamSignInPanel(model, autoFocus = false, inline = true, fillHeight = false, onClose = {})
    }
}

@Composable
private fun GamesCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    val stats by produceState<LibraryStats?>(null, revision) {
        value = withContext(Dispatchers.IO) {
            val games = SteamUninstaller.all(SteamPaths.APP_LIBRARY)
            var free = SteamPaths.APP_LIBRARY
            while (!free.exists() && free.parentFile != null) free = free.parentFile!!
            LibraryStats(games, games.sumOf { it.sizeOnDisk }, free.usableSpace)
        }
    }
    var confirming by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    Card {
        Title("Games")
        val s = stats
        if (s == null) Hint("Looking at the library…")
        else {
            Text("${s.games.size} installed by SkyNetEmu, ${size(s.bytes)}. ${size(s.free)} free.")
            Hint("They are in SkyNetEmu/SteamLibrary on shared storage. Games the Steam client installed are not counted here.")
        }
        OutlinedButton(onClick = { SteamTab.enter(context, force = true); Toast.makeText(context, "Refreshing your library…", Toast.LENGTH_SHORT).show() }) { Text("Refresh library") }
        Hint("Delete all Steam games removes every game SkyNetEmu installed and its shortcut. Your saves, Custom games and the Steam client's games stay.")
        Button(
            onClick = { confirming = true },
            enabled = !working && (s?.games?.isNotEmpty() == true),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        ) { Text(if (working) "Deleting…" else "Delete all Steam games") }
    }
    if (confirming) {
        val s = stats
        var understood by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Delete all Steam games?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("This deletes ${s?.games?.size ?: 0} ${if (s?.games?.size == 1) "game" else "games"} (${size(s?.bytes ?: 0)}) from this device and their shortcuts. It cannot be undone, but you can download them again from the Steam tab.")
                    Text("Your saves, your Custom games and the games the Steam client installed are not touched.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = understood, onCheckedChange = { understood = it })
                        Text("I understand, delete them")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = understood, onClick = {
                    confirming = false
                    working = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { SteamGameShortcuts.deleteAll(context) }
                        working = false
                        revision++
                        Toast.makeText(context, if (result.failed.isEmpty()) "Deleted ${result.deleted} ${if (result.deleted == 1) "game" else "games"} (${size(result.freedBytes)})." else result.failed.first(), Toast.LENGTH_LONG).show()
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

private fun relative(atMillis: Long): String {
    val now = System.currentTimeMillis()
    return if (now - atMillis < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(atMillis, now, DateUtils.MINUTE_IN_MILLIS).toString()
}
