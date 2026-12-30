package com.skynetemu.app.downloads

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Accent = Color(0xFF66C0F4)

/** The download center: what runs, what waits, and what ended recently, for every provider. */
@Composable
fun DownloadsScreen() {
    val entries by DownloadCenter.entries.collectAsState()
    val running = entries.firstOrNull { it.state is DownloadState.Running }
    val queued = entries.filter { it.state is DownloadState.Queued }
    val stopped = entries.filter { it.state is DownloadState.Paused || it.state === DownloadState.Removing || (it.state is DownloadState.Failed && it.resumable) }
    val finished = entries.filter { it.state.finished && it !in stopped }.sortedByDescending { it.finishedAt }
    // The notification's Cancel comes here to ask.
    val asked by DownloadNavigation.cancelAsked.collectAsState()
    asked?.let { id ->
        val entry = entries.firstOrNull { it.id == id && it.state !is DownloadState.Done && it.state !== DownloadState.Cancelled && it.state !== DownloadState.Removing }
        if (entry != null) CancelDownloadDialog(entry) { DownloadNavigation.cancelAsked.value = null }
        else LaunchedEffect(id) { DownloadNavigation.cancelAsked.value = null }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        if (running == null && queued.isEmpty() && stopped.isEmpty() && finished.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Download, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text("No downloads", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text("Games you install from a store show up here while they download, and wait here in line.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Box
        }
        LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (running != null) {
                item("running") { RunningCard(running) }
            }
            if (queued.isNotEmpty()) {
                item("queued-header") { SectionTitle("Up next", queued.size.toString()) }
                items(queued, key = { "q:" + it.id }) { QueuedRow(it, first = it.id == queued.first().id) }
            }
            if (stopped.isNotEmpty()) {
                item("stopped-header") { SectionTitle("Paused", stopped.size.toString()) }
                items(stopped, key = { "p:" + it.id }) { StoppedRow(it) }
            }
            if (finished.isNotEmpty()) {
                item("finished-header") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SectionTitle("Finished", null) }
                        TextButton(onClick = { DownloadCenter.clearFinished() }) { Text("Clear") }
                    }
                }
                items(finished, key = { "f:" + it.id }) { FinishedRow(it) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, count: String?) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (count != null) Text("  $count", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Cover(entry: DownloadEntry, width: Dp, height: Dp) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, entry.id) {
        value = withContext(Dispatchers.IO) { DownloadProviders.get(entry.provider)?.cover(context, entry.itemKey) }
    }
    val image = bitmap
    val shape = RoundedCornerShape(10.dp)
    if (image != null) Image(image.asImageBitmap(), null, Modifier.size(width, height).clip(shape), contentScale = ContentScale.Crop)
    else Box(Modifier.size(width, height).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Text(entry.title.split(Regex("\\s+")).filter { it.isNotBlank() }.take(2).map { it.first() }.joinToString("").uppercase(),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProviderChip(name: String) {
    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF1B2838)) {
        Text(name.uppercase(), Modifier.padding(horizontal = 7.dp, vertical = 2.dp), color = Color(0xFFC7D5E0),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Tapping a row opens the item in its provider's own screen (a game's page), when the provider has one. */
@Composable
private fun openAction(entry: DownloadEntry): () -> Unit {
    val context = LocalContext.current
    return { DownloadProviders.get(entry.provider)?.open(context, entry.itemKey)?.let { try { it.send() } catch (e: android.app.PendingIntent.CanceledException) { } } }
}

@Composable
private fun RunningCard(entry: DownloadEntry) {
    val state = entry.state as DownloadState.Running
    var confirm by remember { mutableStateOf(false) }
    val open = openAction(entry)
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant, border = BorderStroke(1.dp, Accent.copy(.35f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = open)) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Cover(entry, 84.dp, 112.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProviderChip(entry.provider)
                            Spacer(Modifier.width(8.dp))
                            Text(if (state.checking) "Checking the files already on the device…" else state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (entry.pausable) {
                        OutlinedButton(onClick = { DownloadCenter.pause(entry.id) }) { Text("Pause") }
                        Spacer(Modifier.width(8.dp))
                    }
                    OutlinedButton(onClick = { confirm = true }) { Text("Cancel") }
                }
                val fraction = if (state.total > 0 && !state.checking) (state.done.toFloat() / state.total).coerceIn(0f, 1f) else -1f
                if (fraction >= 0f) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = Accent)
                else LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = Accent)
                Text(if (state.checking) "Nothing to download yet: the game's files are being compared with what is already here."
                    else if (state.total > 0) "${DownloadFormat.size(state.done)} of ${DownloadFormat.size(state.total)} · ${(fraction * 100).toInt()} %" else "${DownloadFormat.size(state.done)} downloaded",
                    style = MaterialTheme.typography.bodyMedium)
                // The time taken ticks every second between the byte counts that arrive.
                val now by produceState(System.currentTimeMillis(), state.startedAtMillis) {
                    while (true) { value = System.currentTimeMillis(); delay(1000) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Stat("Speed", DownloadFormat.speed(state.bytesPerSecond), Modifier.weight(1f))
                    Stat("Time left", if (state.etaSeconds >= 0) DownloadFormat.duration(state.etaSeconds) else "-", Modifier.weight(1f))
                    Stat("Time taken", DownloadFormat.duration(((now - state.startedAtMillis) / 1000).coerceAtLeast(0)), Modifier.weight(1f))
                }
            }
        }
    }
    if (confirm) CancelDownloadDialog(entry) { confirm = false }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun QueuedRow(entry: DownloadEntry, first: Boolean) {
    var confirm by remember { mutableStateOf(false) }
    val open = openAction(entry)
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(.6f), modifier = Modifier.fillMaxWidth().clickable(onClick = open)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(entry, 48.dp, 64.dp)
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProviderChip(entry.provider)
                    Spacer(Modifier.width(8.dp))
                    Text(if (entry.totalBytes > 0) "Waiting · ${DownloadFormat.size(entry.totalBytes)}" else "Waiting",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!first) IconButton(onClick = { DownloadCenter.moveToFront(entry.id) }) { Icon(Icons.Outlined.KeyboardArrowUp, "Download next") }
            if (entry.pausable) IconButton(onClick = { DownloadCenter.pause(entry.id) }) { Icon(Icons.Outlined.Pause, "Pause") }
            IconButton(onClick = { if (entry.fetched > 0) confirm = true else DownloadCenter.cancel(entry.id) }) { Icon(Icons.Outlined.Close, "Remove from the queue") }
        }
    }
    if (confirm) CancelDownloadDialog(entry) { confirm = false }
}

/** A download that stopped and can go on: paused, failed, or being removed. */
@Composable
private fun StoppedRow(entry: DownloadEntry) {
    val open = openAction(entry)
    var confirm by remember { mutableStateOf(false) }
    val failed = entry.state as? DownloadState.Failed
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(.6f), modifier = Modifier.fillMaxWidth().clickable(onClick = open)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(entry, 48.dp, 64.dp)
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    failed?.message ?: if (entry.state === DownloadState.Removing) "Removing the files…" else "Paused" + DownloadFormat.part(entry),
                    style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (failed != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entry.resumable) {
                OutlinedButton(onClick = { DownloadCenter.resume(entry.id) }) { Text("Continue") }
                IconButton(onClick = { confirm = true }) { Icon(Icons.Outlined.Close, "Cancel and delete the files") }
            }
        }
    }
    if (confirm) CancelDownloadDialog(entry) { confirm = false }
}

/** Asks before a download is cancelled, because what it fetched is deleted. */
@Composable
fun CancelDownloadDialog(entry: DownloadEntry, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (entry.task?.keeps == null) "Cancel the download?" else "Cancel the update?") },
        text = {
            Text(entry.title + ": " + (if (entry.fetched > 0) "${DownloadFormat.size(entry.fetched)} that were downloaded are deleted." else "what was downloaded is deleted.") +
                (entry.task?.keeps?.let { " $it" } ?: "") + if (entry.pausable) " To go on later, pause it instead." else "")
        },
        confirmButton = { TextButton(onClick = { onClose(); DownloadCenter.cancel(entry.id) }) { Text(if (entry.task?.keeps == null) "Cancel and delete" else "Cancel the update", color = MaterialTheme.colorScheme.error) } },
        dismissButton = {
            if (entry.pausable) TextButton(onClick = { onClose(); DownloadCenter.pause(entry.id) }) { Text("Pause") }
            TextButton(onClick = onClose) { Text("Keep it") }
        },
    )
}

@Composable
private fun FinishedRow(entry: DownloadEntry) {
    val open = openAction(entry)
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(.35f), modifier = Modifier.fillMaxWidth().clickable(onClick = open)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(entry, 48.dp, 64.dp)
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val ago = System.currentTimeMillis() - entry.finishedAt
                val when_ = if (ago < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(entry.finishedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                when (val s = entry.state) {
                    is DownloadState.Done -> Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = Color(0xFF59BF40))
                            Spacer(Modifier.width(6.dp))
                            Text("Finished in ${DownloadFormat.duration(s.elapsedSeconds)}" + (if (entry.totalBytes > 0) " · ${DownloadFormat.size(entry.totalBytes)}" else "") + " · $when_",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s.note.isNotEmpty()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = Color(0xFFE8B84A), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    is DownloadState.Failed -> Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    else -> Text("Cancelled · $when_", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (entry.task != null && entry.state !is DownloadState.Done) IconButton(onClick = { DownloadCenter.retry(entry.id) }) { Icon(Icons.Outlined.Refresh, "Try again") }
            IconButton(onClick = { DownloadCenter.remove(entry.id) }) { Icon(Icons.Outlined.Close, "Dismiss") }
        }
    }
}
