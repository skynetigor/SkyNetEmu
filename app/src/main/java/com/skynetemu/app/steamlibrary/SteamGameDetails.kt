package com.skynetemu.app.steamlibrary

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadFormat
import com.skynetemu.app.downloads.DownloadState
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import com.winlator.cmod.MainActivity
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.SteamAppInfo
import com.winlator.cmod.linux.SteamPaths
import com.winlator.cmod.ui.applyAppFullscreen
import com.winlator.cmod.ui.theme.WinZTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** What the page of a Steam game knows of the versions to install: Steam's data for the game (read when the page opens), or why that failed. */
sealed interface DetailsLoad {
    object Loading : DetailsLoad
    class Ready(val info: SteamAppInfo, val platforms: List<String>, val owned: Set<Long>?, val linuxHasSetup: Boolean,
        val profile: com.winlator.cmod.gameprofile.GameProfile?) : DetailsLoad
    class Failed(val message: String) : DetailsLoad
}

/** One installed version of the game on its page. [shortcut] is null while it has none yet; [problem] says why it could not get one. */
class CopyRow(val game: InstalledSteamGame, val shortcut: Shortcut?, val problem: String?)

/** The state behind the page of one Steam game: its installed versions, Steam's data for it, and the choice of platform and version. The downloads are the download center's. */
class SteamDetailsModel(private val context: Context, val appId: Long, val name: String, knownPlatforms: List<String>) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-details").apply { isDaemon = true } }
    private val library: File = SteamPaths.APP_LIBRARY
    val load = MutableStateFlow<DetailsLoad>(DetailsLoad.Loading)
    /** Platforms to offer before Steam's own data arrives. */
    val platformsAtFirst: List<String> = knownPlatforms
    @Volatile private var closed = false

    init {
        refresh()
    }

    fun refresh() {
        load.value = DetailsLoad.Loading
        worker.execute {
            try {
                val session = SteamLibraryHub.acquire(context)
                try {
                    val info = session.appInfo(appId) ?: throw IOException("Steam has no data for this game.")
                    val owned = try { session.ownedAppIds() } catch (e: IOException) { null }
                    if (!closed) load.value = DetailsLoad.Ready(info, SteamInstallPlanner.platforms(info).ifEmpty { platformsAtFirst }, owned,
                        SteamPlatformChoice.linuxHasSetup(context, appId), SteamVersions.profile(context, appId))
                } finally {
                    SteamLibraryHub.release()
                }
            } catch (e: IOException) {
                if (!closed) load.value = DetailsLoad.Failed(e.message ?: "Steam could not be reached.")
            } catch (e: RuntimeException) {
                if (!closed) load.value = DetailsLoad.Failed("Steam could not be reached.")
            }
        }
    }

    /** The installed versions, with their shortcuts. */
    val copies = MutableStateFlow<List<CopyRow>>(emptyList())
    /** Files of a download that was cancelled before the app kept a record of it: nothing says what they are, so they can only be deleted. */
    val leftover = MutableStateFlow<File?>(null)
    private val copiesWorker = Executors.newSingleThreadExecutor { Thread(it, "steam-copies").apply { isDaemon = true } }

    /**
     * Reads what is installed; reading the shortcuts also makes the missing ones. A Windows game's shortcut comes a little later (its environment is made first), so this looks
     * again until every version has one or the reason why not.
     */
    fun reload() {
        if (closed) return
        copiesWorker.execute {
            for (attempt in 0 until 90) {
                if (closed) return@execute
                val games = SteamUninstaller.copies(library, appId)
                val shortcuts = if (games.isEmpty()) emptyList() else com.winlator.cmod.container.ContainerManager(context).loadShortcuts().filterNotNull()
                    .filter { it.file != null && SteamGameShortcuts.appId(it) == appId }
                val problems = com.skynetemu.app.platform.SteamWindowsGames.problems.value
                val rows = games.map { g -> CopyRow(g, shortcuts.firstOrNull { SteamCopies.of(it) == g.copyId }, problems[g.key]?.reason) }
                copies.value = rows
                leftover.value = (load.value as? DetailsLoad.Ready)?.let { SteamUnfinished.leftover(library, appId, it.info.installDir) }
                if (rows.none { it.shortcut == null && it.problem == null }) return@execute
                Thread.sleep(2000)
            }
        }
    }

    fun deleteLeftover() {
        val folder = leftover.value ?: return
        leftover.value = null
        copiesWorker.execute { folder.deleteRecursively() }
        reload()
    }

    fun versions(ready: DetailsLoad.Ready, platform: String): List<SteamVersionChoice> = SteamVersions.of(ready.info, ready.profile, platform)

    /** What installing [version] would do. Reads the storage: off the main thread. */
    fun plan(ready: DetailsLoad.Ready, platform: String, version: SteamVersionChoice): SteamPlanResult {
        // The Steam client of a Linux container can have the game too: the app's list keeps one main copy per game, so ours becomes a further one.
        val steam = com.skynetemu.app.platform.AppPlatforms.steam().containers().find(com.winlator.cmod.container.ContainerManager(context))
        val client = steam?.let { com.winlator.cmod.linux.LinuxSteamGames.game(it, appId.toString()) }?.takeIf { it.library != library }
        return SteamInstallPlanner.plan(ready.info, platform, version, "english", ready.owned, library, mainTaken = client != null)
    }

    fun start(plan: SteamInstallPlan) {
        SteamDownloads.start(context, plan)
    }

    fun freeBytes(): Long {
        var check: File? = library
        while (check != null && !check.exists()) check = check.parentFile
        return check?.usableSpace ?: 0
    }

    override fun close() {
        closed = true
        worker.shutdown()
        copiesWorker.shutdownNow()
    }
}

/** The page of a Steam game (opened from the Steam tab or a download): what is installed, what downloads, and the other versions to install. */
class SteamGameDetailFragment : Fragment() {
    private var model: SteamDetailsModel? = null

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, savedInstanceState: Bundle?): View {
        val appId = requireArguments().getLong(ARG_ID)
        val name = requireArguments().getString(ARG_NAME).orEmpty()
        val platforms = requireArguments().getStringArrayList(ARG_PLATFORMS).orEmpty()
        val m = SteamDetailsModel(requireContext().applicationContext, appId, name, platforms)
        model = m
        (requireActivity() as? AppCompatActivity)?.supportActionBar?.title = name
        applyAppFullscreen(activity as? MainActivity)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { WinZTheme { SteamGameDetailScreen(m, ::openDetails) { parentFragmentManager.popBackStack() } } }
            post { applyChrome() }
        }
    }

    /** The details page of an installed version (its settings, saves, folder). */
    private fun openDetails(shortcut: Shortcut) {
        parentFragmentManager.beginTransaction().addToBackStack(null)
            .replace(com.winlator.cmod.R.id.FLFragmentContainer, com.winlator.cmod.GameDetailFragment(shortcut.file.path)).commit()
    }

    private fun applyChrome() {
        val main = activity as? MainActivity ?: return
        main.setDetailMode(true)
        if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            main.setBottomNavigationVisible(true)
            main.setMainToolbarVisible(false)
        }
    }

    override fun onResume() {
        super.onResume()
        applyChrome()
        model?.reload()
    }

    override fun onPause() {
        if (resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) (activity as? MainActivity)?.setDetailMode(false)
        super.onPause()
    }

    override fun onDestroyView() {
        model?.close()
        model = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_ID = "app_id"
        private const val ARG_NAME = "name"
        private const val ARG_PLATFORMS = "platforms"

        @JvmStatic
        fun create(game: OwnedGame): SteamGameDetailFragment = SteamGameDetailFragment().apply {
            arguments = Bundle().apply {
                putLong(ARG_ID, game.appId)
                putString(ARG_NAME, game.name)
                putStringArrayList(ARG_PLATFORMS, ArrayList(game.platforms))
            }
        }
    }
}

private fun platformLabel(platform: String) = when (platform) {
    "linux" -> "Linux"
    "windows" -> "Windows"
    else -> platform.replaceFirstChar { it.uppercase() }
}

private fun megabytes(bytes: Long): String = DownloadFormat.size(bytes)

@Composable
private fun SteamGameDetailScreen(model: SteamDetailsModel, onDetails: (Shortcut) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val load by model.load.collectAsState()
    val queue by DownloadCenter.entries.collectAsState()
    val downloads = queue.filter { e -> (e.task as? SteamDownloadTask)?.plan?.appId == model.appId && e.state !== DownloadState.Cancelled && e.state !is DownloadState.Done }
    val finished = queue.filter { (it.task as? SteamDownloadTask)?.plan?.appId == model.appId && it.state is DownloadState.Done }
    val copies by model.copies.collectAsState()
    val leftover by model.leftover.collectAsState()
    // A download that ended changes what is installed.
    val stage = queue.filter { it.itemKey == model.appId.toString() }.map { it.id to it.state::class }
    LaunchedEffect(stage, load) { model.reload() }
    val art by produceState<Bitmap?>(null, model.appId) { value = withContext(Dispatchers.IO) { SteamArt.cover(context, model.appId) } }
    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        art?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.93f), Color.Black.copy(.72f), Color.Black.copy(.35f)))))
        Surface(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 16.dp).size(44.dp),
            shape = RoundedCornerShape(12.dp), color = Color.Black.copy(.62f), contentColor = Color.White,
            border = BorderStroke(1.dp, Color.White.copy(.16f)),
        ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.ArrowBack, "Back", Modifier.size(24.dp)) } }
        // A tablet or wide window: the panel on the left, centred. A narrow or short one (a phone): the panel under the back button, scrolling.
        val compact = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp < 600 || it.screenHeightDp < 480 }
        Column(
            (if (compact) Modifier.align(Alignment.TopStart).padding(start = 12.dp, end = 12.dp, top = 68.dp, bottom = 12.dp)
            else Modifier.align(Alignment.CenterStart).padding(start = 78.dp, end = 24.dp, top = 24.dp, bottom = 24.dp))
                .widthIn(max = 590.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = RoundedCornerShape(20.dp), color = Color.Black.copy(.5f), border = BorderStroke(1.dp, Color.White.copy(.16f)), contentColor = Color.White) {
                Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(model.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    downloads.forEach { DownloadBlock(it) }
                    if (copies.isNotEmpty()) {
                        Text("On this device", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        copies.forEach { row ->
                            CopyBlock(row, finished.firstOrNull { SteamDownloads.copyOf(it) == row.game.copyId }?.state as? DownloadState.Done, onDetails) { model.reload() }
                        }
                    }
                    if (leftover != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("There are files of an earlier, cancelled download.", Modifier.weight(1f), color = Color(0xFFE8B84A))
                        OutlinedButton(onClick = { model.deleteLeftover() }) { Text("Delete them") }
                    }
                    if (copies.isNotEmpty() || downloads.isNotEmpty()) {
                        androidx.compose.material3.HorizontalDivider(color = Color.White.copy(.16f))
                        Text("Install another version", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Choice(model, load, stage to copies)
                }
            }
        }
    }
}

/** One installed version: what it is, and Play, Details and Delete. */
@Composable
private fun CopyBlock(row: CopyRow, justFinished: DownloadState.Done?, onDetails: (Shortcut) -> Unit, onChanged: () -> Unit) {
    val activity = LocalContext.current as? android.app.Activity
    val game = row.game
    Surface(shape = RoundedCornerShape(14.dp), color = Color.White.copy(.07f), contentColor = Color.White, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(androidx.compose.ui.res.painterResource(if (game.platform == "linux") com.winlator.cmod.R.drawable.library_os_linux else com.winlator.cmod.R.drawable.library_os_windows),
                    platformLabel(game.platform), Modifier.size(22.dp), tint = Color.Unspecified)
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(platformLabel(game.platform) + " · " + game.versionLabel.ifEmpty { if (game.branch == "public") "Latest when installed" else game.branch }, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(game.buildId.takeIf { it > 0 }?.let { "build $it" }, game.sizeOnDisk.takeIf { it > 0 }?.let { megabytes(it) }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.65f))
                }
            }
            if (justFinished != null) Text("Installed in ${DownloadFormat.duration(justFinished.elapsedSeconds)}." + if (justFinished.note.isEmpty()) "" else " " + justFinished.note,
                style = MaterialTheme.typography.bodySmall, color = Color(0xFFE8B84A))
            val shortcut = row.shortcut
            if (shortcut == null) {
                if (row.problem == null) Text("Getting it ready to play…", style = MaterialTheme.typography.bodySmall)
                else {
                    Text(row.problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = {
                        com.skynetemu.app.platform.SteamWindowsGames.problems.value -= game.key
                        onChanged()
                    }) { Text("Try again") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shortcut != null) {
                    Button(onClick = { activity?.let { SteamGameShortcuts.launch(it, shortcut) } }) { Text("Play") }
                    OutlinedButton(onClick = { onDetails(shortcut) }) { Text("Details") }
                }
                TextButton(onClick = { activity?.let { SteamGameShortcuts.confirmAndDelete(it, shortcut, game) { onChanged() } } }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** One download of the game: what it is doing, with Pause or Continue, and Cancel. */
@Composable
private fun DownloadBlock(entry: DownloadEntry) {
    var cancelling by remember { mutableStateOf(false) }
    Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    when (val state = entry.state) {
        is DownloadState.Running -> Progress(state)
        DownloadState.Queued -> Text("Waiting in the download queue. It starts when the downloads before it are done.")
        is DownloadState.Paused -> Text("Paused" + DownloadFormat.part(entry))
        DownloadState.Removing -> Text("Removing the files…")
        is DownloadState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
        else -> Unit
    }
    if ((entry.state is DownloadState.Paused || entry.state is DownloadState.Failed) && entry.fetched > 0 && entry.totalBytes > 0)
        LinearProgressIndicator(progress = { (entry.fetched.toFloat() / entry.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = Color.White.copy(.5f))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (entry.pausable) Button(onClick = { DownloadCenter.pause(entry.id) }) { Text("Pause") }
        if (entry.resumable) Button(onClick = { DownloadCenter.resume(entry.id) }) { Text("Continue") }
        if (entry.pausable || entry.resumable) OutlinedButton(onClick = { cancelling = true }) { Text("Cancel") }
    }
    if (cancelling) com.skynetemu.app.downloads.CancelDownloadDialog(entry) { cancelling = false }
}

@Composable
private fun Choice(model: SteamDetailsModel, load: DetailsLoad, revision: Any) {
    when (load) {
        DetailsLoad.Loading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text("Asking Steam about this game…")
        }
        is DetailsLoad.Failed -> {
            Text(load.message, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { model.refresh() }) { Text("Try again") }
        }
        is DetailsLoad.Ready -> ReadyChoice(model, load, revision)
    }
}

@Composable
private fun ReadyChoice(model: SteamDetailsModel, ready: DetailsLoad.Ready, revision: Any) {
    var platform by remember(ready) { mutableStateOf(SteamPlatformChoice.preselect(ready.platforms, ready.linuxHasSetup)) }
    val versions = remember(ready, platform) { model.versions(ready, platform) }
    var version by remember(ready, platform) { mutableStateOf(versions.firstOrNull()) }
    var menu by remember { mutableStateOf(false) }
    // What it would do depends on what is installed and downloading ([revision]).
    val planned by produceState<Pair<SteamVersionChoice?, SteamPlanResult?>?>(null, ready, platform, version, revision) {
        val chosen = version
        value = chosen to if (platform.isEmpty() || chosen == null) null else withContext(Dispatchers.IO) { model.plan(ready, platform, chosen) }
    }

    Text("Platform", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(.72f))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ready.platforms.forEach { p -> FilterChip(selected = p == platform, onClick = { platform = p }, label = { Text(platformLabel(p)) }) }
    }
    SteamPlatformChoice.note(platform, ready.platforms, ready.linuxHasSetup)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.6f)) }
    Text("Version", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(.72f))
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = versions.size > 1) { Text(version?.label ?: "None") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            versions.forEach { v -> DropdownMenuItem(text = { Text(v.label) }, onClick = { version = v; menu = false }) }
        }
    }
    // Still being worked out for the version just chosen.
    val plan = planned?.takeIf { it.first === version }?.second
    val download = (plan as? SteamInstallPlan)?.let { DownloadCenter.entry(SteamDownloads.id(it.appId, it.copyId)) }?.takeIf { it.state.active || it.resumable }
    when {
        planned?.first !== version -> Text("Checking…")
        plan is SteamAlreadyInstalled -> Text("This version is installed.")
        download != null -> Text("This version is in the downloads above.")
        plan is SteamInstallPlan -> {
            val free = model.freeBytes()
            Text((if (plan.downloadBytes > 0) "Download ${megabytes(plan.downloadBytes)}, " else "") + (if (plan.installBytes > 0) "${megabytes(plan.installBytes)} on disk, " else "") + "${megabytes(free)} free.")
            Text(if (plan.copyId.isEmpty()) "Installs to SkyNetEmu/SteamLibrary." else "Installs next to the other versions, as \"${plan.title}\". It takes its own space and shares the game's saves.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.6f))
            val installFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            // With a controller the primary action has the focus, so A installs.
            androidx.compose.runtime.LaunchedEffect(plan) { if (com.winlator.cmod.ui.GamepadNavigation.inUse.value) runCatching { installFocus.requestFocus() } }
            Button(onClick = { model.start(plan) }, modifier = Modifier.fillMaxWidth().height(52.dp).focusRequester(installFocus), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.Download, null); Spacer(Modifier.size(8.dp)); Text("Install", fontWeight = FontWeight.Bold)
            }
        }
        plan is SteamInstallRefusal -> Text(plan.reason, color = MaterialTheme.colorScheme.error)
        else -> Text("This game has no files to install.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Progress(state: DownloadState.Running) {
    Text(if (state.checking) "Checking the files already on the device…" else state.message)
    if (state.checking) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Nothing to download yet: the game's files are being compared with what is already here.", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(.85f))
    } else if (state.total > 0) {
        LinearProgressIndicator(progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Text("${DownloadFormat.size(state.done)} of ${DownloadFormat.size(state.total)}", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(.85f))
    } else LinearProgressIndicator(Modifier.fillMaxWidth())
    // The time taken ticks every second, between the byte counts that arrive.
    val now by produceState(System.currentTimeMillis(), state.startedAtMillis) {
        while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Stat("Speed", DownloadFormat.speed(state.bytesPerSecond), Modifier.weight(1f))
        Stat("Time left", if (state.etaSeconds >= 0) DownloadFormat.duration(state.etaSeconds) else "-", Modifier.weight(1f))
        Stat("Time taken", DownloadFormat.duration(((now - state.startedAtMillis) / 1000).coerceAtLeast(0)), Modifier.weight(1f))
    }
    Text("The download goes on if you leave this page or the app.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.6f))
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(.6f))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
