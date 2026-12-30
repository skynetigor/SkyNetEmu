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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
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
import com.skynetemu.app.steamlibrary.SteamDownloads
import com.skynetemu.app.steamlibrary.SteamGameLibrary
import com.skynetemu.app.steamlibrary.SteamUpdates
import com.skynetemu.app.downloads.CancelDownloadDialog
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadFormat
import com.skynetemu.app.downloads.DownloadState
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

/** The art of a Steam game that is not on the device: grey, and while its first version downloads the colour comes up from the bottom as far as it has got. */
@Composable
internal fun SteamPageArtwork(item: LibraryItem, modifier: Modifier) {
    val context = LocalContext.current
    val appId = if (item.ownedAppId != 0L) item.ownedAppId else item.steamAppId
    val art by produceState<Bitmap?>(null, appId) { value = withContext(Dispatchers.IO) { SteamArt.cover(context, appId) } }
    val image = art
    val entry = downloadOf(item)
    val inColour = item.downloadId.isNotEmpty() && (entry == null || entry.state is DownloadState.Done)
    val shown by animateFloatAsState(entry?.let { fraction(it) } ?: 0f, animationSpec = tween(900), label = "download-fill")
    Box(modifier) {
        if (image != null) {
            Image(image.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, colorFilter = if (inColour) null else NotHere)
            if (!inColour && shown > 0f) Image(image.asImageBitmap(), null,
                Modifier.matchParentSize().drawWithContent { clipRect(top = size.height * (1f - shown)) { this@drawWithContent.drawContent() } },
                contentScale = ContentScale.Crop)
        } else Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Text(item.name.split(Regex("\\s+")).filter { it.isNotBlank() }.take(2).map { it.first() }.joinToString("").uppercase(),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        // Complete, and the library does not have it yet.
        if (item.downloadId.isNotEmpty()) DownloadMarks(entry, finishing = entry == null || entry.state is DownloadState.Done, Modifier.matchParentSize())
    }
}

/** What an installed Steam game's tile says over its art: the state of a download of another version, that Play cannot start, and how many versions there are. */
/** Steam has a newer build of an installed version of the game, and it is not on its way. */
@Composable
private fun updatable(item: LibraryItem): Boolean {
    val updates by SteamUpdates.available.collectAsState()
    val games by SteamGameLibrary.games.collectAsState()
    return games[item.steamGameId]?.versions.orEmpty().any { v ->
        v.files.any { f -> SteamUpdates.of(updates, f) != null && DownloadCenter.entry(SteamDownloads.id(f.appId, f.copyId))?.let { it.state.active || it.resumable } != true }
    }
}

@Composable
internal fun SteamGameMarks(item: LibraryItem, modifier: Modifier) {
    val entry = downloadOf(item)
    BoxWithConstraints(modifier) {
        val small = maxWidth < SMALL_TILE
        val gap = if (small) 5.dp else 8.dp
        if (entry != null && entry.state !is DownloadState.Done) DownloadMarks(entry, finishing = false, Modifier.matchParentSize())
        else if (item.problem) DownloadChip(Icons.Outlined.ErrorOutline, "It cannot be played", "", small, Modifier.align(Alignment.BottomStart).padding(gap), Color(0xFF8C1D18))
        else if (updatable(item)) DownloadChip(Icons.Outlined.Download, "Update", "", small, Modifier.align(Alignment.BottomStart).padding(gap))
        else if (item.runs.isEmpty()) DownloadChip(Icons.Outlined.Schedule, "Finishing…", "", small, Modifier.align(Alignment.BottomStart).padding(gap))
        if (item.versionCount > 1 && entry?.state !is DownloadState.Running)
            DownloadChip(Icons.Outlined.Layers, "${item.versionCount} versions", item.versionCount.toString(), small, Modifier.align(Alignment.BottomEnd).padding(gap))
    }
}

@Composable
private fun downloadOf(item: LibraryItem): DownloadEntry? {
    if (item.downloadId.isEmpty()) return null
    val queue by DownloadCenter.entries.collectAsState()
    return queue.firstOrNull { it.id == item.downloadId }
}

@Composable
private fun DownloadMarks(entry: DownloadEntry?, finishing: Boolean, modifier: Modifier) {
    val state = entry?.state
    val shown by animateFloatAsState(entry?.let { fraction(it) } ?: 0f, animationSpec = tween(900), label = "download-strip")
    BoxWithConstraints(modifier) {
        val small = maxWidth < SMALL_TILE
        val corner = Modifier.align(Alignment.BottomStart).padding(if (small) 5.dp else 8.dp)
        when {
            state is DownloadState.Running -> ProgressStrip(state, shown, small, Modifier.align(Alignment.BottomStart))
            state === DownloadState.Queued -> DownloadChip(Icons.Outlined.Schedule, "Queued", "", small, corner)
            state is DownloadState.Paused -> DownloadChip(Icons.Outlined.Pause, "Paused" + percent(entry).let { if (it.isEmpty()) it else " · $it" }, percent(entry), small, corner)
            state === DownloadState.Removing -> DownloadChip(Icons.Outlined.DeleteOutline, "Removing…", "", small, corner)
            state is DownloadState.Failed -> DownloadChip(Icons.Outlined.ErrorOutline, "Download failed", "", small, corner, Color(0xFF8C1D18))
            finishing -> DownloadChip(Icons.Outlined.Schedule, "Finishing…", "", small, corner)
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

/** The menu of a Steam game's tile (long press, or the menu button of a controller) when it downloads or has several versions or platforms: only what is clear without naming one. */
@Composable
internal fun SteamTileMenu(item: LibraryItem, cb: LibraryCallbacks, close: () -> Unit) {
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
                if (item.runs.isNotEmpty()) MenuRow(Icons.Outlined.PlayArrow, "Play ${item.runsLabel}") { close(); cb.onRun(item.shortcutPath) }
                MenuRow(Icons.Outlined.Layers, if (item.steamGameId != 0L) "Versions and platforms" else "Details") { close(); cb.onOpen(item.shortcutPath) }
                if (item.steamGameId != 0L) MenuRow(if (item.favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, if (item.favorite) "Remove from favourites" else "Add to favourites") {
                    close(); cb.onAction(item.shortcutPath, LibraryComposeHost.ACTION_FAVORITE)
                }
                if (entry?.pausable == true) MenuRow(Icons.Outlined.Pause, "Pause the download") { close(); DownloadCenter.pause(entry.id) }
                if (entry?.resumable == true) MenuRow(Icons.Outlined.Download, "Continue the download") { close(); DownloadCenter.resume(entry.id) }
                if (entry?.state === DownloadState.Queued && queue.any { it.state is DownloadState.Running })
                    MenuRow(Icons.Outlined.KeyboardArrowUp, "Download next") { close(); DownloadCenter.moveToFront(entry.id) }
                if (entry != null && (entry.pausable || entry.resumable)) MenuRow(Icons.Outlined.DeleteOutline, "Cancel the download") { cancelling = true }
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
