package com.winlator.cmod.ui.library

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skynetemu.app.downloads.CancelDownloadDialog
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadFormat
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.platform.SteamWindowsGames
import com.skynetemu.app.steamlibrary.SteamArt
import com.winlator.cmod.ui.GamepadNavigation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Grey and darker, but opaque: the background must not show through the tile. */
private val NotHere = ColorFilter.colorMatrix(ColorMatrix().apply {
    setToSaturation(0f)
    timesAssign(ColorMatrix(floatArrayOf(
        .55f, 0f, 0f, 0f, 0f,
        0f, .55f, 0f, 0f, 0f,
        0f, 0f, .55f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f)))
})

/**
 * The art of a tile that opens a Steam page. A game of the Owned list: in colour with a check mark when a version is installed, else grey. A download: grey, and the colour
 * comes up from the bottom as far as it has got, with what it is doing on a strip.
 */
@Composable
internal fun SteamPageArtwork(item: LibraryItem, modifier: Modifier) {
    val context = LocalContext.current
    val appId = if (item.ownedAppId != 0L) item.ownedAppId else item.steamAppId
    val art by produceState<Bitmap?>(null, appId) { value = withContext(Dispatchers.IO) { SteamArt.cover(context, appId) } }
    val image = art
    val entry = if (item.downloadId.isEmpty()) null else {
        val queue by DownloadCenter.entries.collectAsState()
        queue.firstOrNull { it.id == item.downloadId }
    }
    val state = entry?.state
    val inColour = item.ownedInstalled || (item.downloadId.isNotEmpty() && (state == null || state is DownloadState.Done))
    val shown by animateFloatAsState(entry?.let { fraction(it) } ?: 0f, animationSpec = tween(900), label = "download-fill")
    BoxWithConstraints(modifier) {
        val small = maxWidth < SMALL_TILE
        if (image != null) {
            Image(image.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, colorFilter = if (inColour) null else NotHere)
            if (!inColour && shown > 0f) Image(image.asImageBitmap(), null,
                Modifier.matchParentSize().drawWithContent { clipRect(top = size.height * (1f - shown)) { this@drawWithContent.drawContent() } },
                contentScale = ContentScale.Crop)
        } else Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Text(item.name.split(Regex("\\s+")).filter { it.isNotBlank() }.take(2).map { it.first() }.joinToString("").uppercase(),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        val corner = Modifier.align(Alignment.BottomStart).padding(if (small) 5.dp else 8.dp)
        when {
            item.ownedAppId != 0L -> if (item.ownedInstalled) Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp), shape = CircleShape, color = Color(0xFF2E7D32)) {
                Icon(Icons.Outlined.Check, "Installed", Modifier.padding(3.dp).size(14.dp), tint = Color.White)
            }
            state is DownloadState.Running -> ProgressStrip(state, shown, small, Modifier.align(Alignment.BottomStart))
            state === DownloadState.Queued -> DownloadChip(Icons.Outlined.Schedule, "Queued", "", small, corner)
            state is DownloadState.Paused -> DownloadChip(Icons.Outlined.Pause, "Paused" + percent(entry).let { if (it.isEmpty()) it else " · $it" }, percent(entry), small, corner)
            state === DownloadState.Removing -> DownloadChip(Icons.Outlined.DeleteOutline, "Removing…", "", small, corner)
            state is DownloadState.Failed -> DownloadChip(Icons.Outlined.ErrorOutline, "Download failed", "", small, corner, Color(0xFF8C1D18))
            // Complete, and still without a shortcut.
            else -> {
                val problems by SteamWindowsGames.problems.collectAsState()
                if (item.steamKey in problems) DownloadChip(Icons.Outlined.ErrorOutline, "Setup failed", "", small, corner, Color(0xFF8C1D18))
                else DownloadChip(Icons.Outlined.Schedule, "Finishing…", "", small, corner)
            }
        }
    }
}

/** How far the download is, 0 to 1; what it had before a pause counts while it compares its files again. */
private fun fraction(entry: DownloadEntry): Float {
    val running = entry.state as? DownloadState.Running
    val total = running?.total?.takeIf { it > 0 } ?: (entry.state as? DownloadState.Paused)?.total?.takeIf { it > 0 } ?: entry.totalBytes
    return if (total <= 0) 0f else (maxOf(running?.done ?: 0, entry.fetched).toFloat() / total).coerceIn(0f, 1f)
}

private fun percent(entry: DownloadEntry?): String = entry?.let { fraction(it) }?.takeIf { it > 0f }?.let { "${(it * 100).toInt()} %" }.orEmpty()

/** Narrower than this, a tile has room for an icon and a number, not for words. */
private val SMALL_TILE = 110.dp

@Composable
private fun DownloadChip(icon: ImageVector, text: String, short: String, small: Boolean, modifier: Modifier, color: Color = Color(0xFF1B2838)) {
    if (!small) return TileChip(icon, text, color, modifier)
    Surface(modifier.clearAndSetSemantics { contentDescription = text }, shape = RoundedCornerShape(8.dp), color = color) {
        Row(Modifier.padding(horizontal = 5.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(14.dp), tint = Color.White)
            if (short.isNotEmpty()) Text(short, Modifier.padding(start = 3.dp), style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
        }
    }
}

@Composable
private fun ProgressStrip(running: DownloadState.Running, shown: Float, small: Boolean, modifier: Modifier) {
    val side = if (small) 6.dp else 8.dp
    Column(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.85f))))
        .padding(start = side, end = side, top = if (small) 12.dp else 18.dp, bottom = side)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!small) {
                Icon(Icons.Outlined.Download, null, Modifier.size(14.dp), tint = Color.White)
                Spacer(Modifier.width(4.dp))
            }
            val speed = if (!small && running.bytesPerSecond > 0) " · " + DownloadFormat.speed(running.bytesPerSecond) else ""
            Text(if (running.stopping) running.message else if (running.checking) (if (small) "Checking" else "Checking files…") else if (running.total > 0) "${(running.done * 100 / running.total).coerceIn(0, 100)} %$speed" else running.message.ifEmpty { "Starting…" },
                style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(5.dp))
        if (running.total > 0 && !running.checking) LinearProgressIndicator(progress = { shown }, modifier = Modifier.fillMaxWidth().height(4.dp),
            color = Color(0xFF66C0F4), trackColor = Color.White.copy(.25f))
        else LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = Color(0xFF66C0F4), trackColor = Color.White.copy(.25f))
    }
}

/** What can be done with a download from its tile (long press, or the menu button of a controller). */
@Composable
internal fun DownloadTileMenu(item: LibraryItem, onOpen: () -> Unit, close: () -> Unit) {
    val queue by DownloadCenter.entries.collectAsState()
    val entry = queue.firstOrNull { it.id == item.downloadId }
    var cancelling by remember { mutableStateOf(false) }
    if (cancelling && entry != null) {
        CancelDownloadDialog(entry, close)
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            GamepadNavigation.Bind()
            Column {
                MenuRow(Icons.Outlined.Info, "Details") { close(); onOpen() }
                if (entry?.pausable == true) MenuRow(Icons.Outlined.Pause, "Pause") { close(); DownloadCenter.pause(entry.id) }
                if (entry?.resumable == true) MenuRow(Icons.Outlined.PlayArrow, "Continue") { close(); DownloadCenter.resume(entry.id) }
                if (entry?.state === DownloadState.Queued && queue.any { it.state is DownloadState.Running })
                    MenuRow(Icons.Outlined.KeyboardArrowUp, "Download next") { close(); DownloadCenter.moveToFront(entry.id) }
                if (entry != null && (entry.pausable || entry.resumable)) MenuRow(Icons.Outlined.DeleteOutline, "Cancel and delete") { cancelling = true }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}

@Composable
private fun MenuRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(icon, null); Spacer(Modifier.width(16.dp)); Text(text, Modifier.weight(1f))
    }
}
