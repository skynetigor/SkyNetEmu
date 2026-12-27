package com.skynetemu.app.steamlibrary

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadFormat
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
import com.winlator.cmod.linux.DepotSelection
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

/** What the page of a game that is not installed knows: Steam's data for it (read when the page opens), or why that failed. */
sealed interface DetailsLoad {
    object Loading : DetailsLoad
    class Ready(val info: SteamAppInfo, val platforms: List<String>, val owned: Set<Long>?) : DetailsLoad
    class Failed(val message: String) : DetailsLoad
}

/** The state behind the page of one game that is not installed: Steam's data for it, the choice of platform and version, and the install (owned by the download center). */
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
                    if (!closed) load.value = DetailsLoad.Ready(info, SteamInstallPlanner.platforms(info).ifEmpty { platformsAtFirst }, owned)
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

    fun branches(info: SteamAppInfo, platform: String): List<String> {
        val names = DepotSelection.branches(info, platform).map { it.name }
        return if ("public" in names) listOf("public") + names.filter { it != "public" } else names
    }

    fun plan(ready: DetailsLoad.Ready, platform: String, branch: String): SteamPlanResult =
        SteamInstallPlanner.plan(ready.info, platform, branch, "english", ready.owned, library)

    fun start(plan: SteamInstallPlan) {
        SteamDownloads.start(context, plan)
    }

    fun cancel() = SteamDownloads.cancel(appId)

    fun freeBytes(): Long {
        var check: File? = library
        while (check != null && !check.exists()) check = check.parentFile
        return check?.usableSpace ?: 0
    }

    /** Back to the choice after a failure. */
    fun dismissFailure() = DownloadCenter.remove(SteamDownloads.id(appId))

    override fun close() {
        closed = true
        worker.shutdown()
    }
}

/** The page of a game of the account that is not installed (opened from the Steam tab): platform, version, size, Install, and the download's progress. */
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
            setContent { WinZTheme { SteamGameDetailScreen(m) { parentFragmentManager.popBackStack() } } }
            post { applyChrome() }
        }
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
private fun SteamGameDetailScreen(model: SteamDetailsModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val load by model.load.collectAsState()
    val queue by DownloadCenter.entries.collectAsState()
    val install = SteamDownloads.installState(queue, model.appId)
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
                    when (val i = install) {
                        is InstallState.Running -> Progress(i, model)
                        InstallState.Queued -> {
                            Text("Waiting in the download queue. It starts when the downloads before it are done; the Downloads tab shows the queue.")
                            OutlinedButton(onClick = { model.cancel() }) { Text("Remove from the queue") }
                        }
                        is InstallState.Done -> Finished(i, onBack)
                        else -> {
                            if (i is InstallState.Failed) Failure(i.message, model)
                            Choice(model, load)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(model: SteamDetailsModel, load: DetailsLoad) {
    when (load) {
        DetailsLoad.Loading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text("Asking Steam about this game…")
        }
        is DetailsLoad.Failed -> {
            Text(load.message, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { model.refresh() }) { Text("Try again") }
        }
        is DetailsLoad.Ready -> ReadyChoice(model, load)
    }
}

@Composable
private fun ReadyChoice(model: SteamDetailsModel, ready: DetailsLoad.Ready) {
    // Linux is preselected whenever the game has a Linux build; the person can pick the other platform and the version.
    var platform by remember(ready) { mutableStateOf(if ("linux" in ready.platforms) "linux" else ready.platforms.firstOrNull().orEmpty()) }
    var branch by remember(ready, platform) { mutableStateOf(model.branches(ready.info, platform).firstOrNull().orEmpty()) }
    var menu by remember { mutableStateOf(false) }
    val branches = remember(ready, platform) { model.branches(ready.info, platform) }
    val plan = remember(ready, platform, branch) { if (platform.isEmpty() || branch.isEmpty()) null else model.plan(ready, platform, branch) }

    Text("Platform", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(.72f))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ready.platforms.forEach { p -> FilterChip(selected = p == platform, onClick = { platform = p }, label = { Text(platformLabel(p)) }) }
    }
    if (platform == "linux") Text("Linux builds run on this device only for some games so far.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.6f))
    Text("Version", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(.72f))
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = branches.size > 1) { Text(if (branch == "public") "Latest (public)" else branch.ifEmpty { "None" }) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            branches.forEach { b -> DropdownMenuItem(text = { Text(if (b == "public") "Latest (public)" else b) }, onClick = { branch = b; menu = false }) }
        }
    }
    when (plan) {
        is SteamInstallPlan -> {
            val free = model.freeBytes()
            Text("Download ${megabytes(plan.downloadBytes)}, ${megabytes(plan.installBytes)} on disk, ${megabytes(free)} free.")
            Text("Installs to SkyNetEmu/SteamLibrary.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.6f))
            val installFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            // With a controller the primary action has the focus, so A installs.
            androidx.compose.runtime.LaunchedEffect(plan) { if (com.winlator.cmod.ui.GamepadNavigation.inUse.value) runCatching { installFocus.requestFocus() } }
            Button(onClick = { model.start(plan) }, modifier = Modifier.fillMaxWidth().height(52.dp).focusRequester(installFocus), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.Download, null); Spacer(Modifier.size(8.dp)); Text("Install", fontWeight = FontWeight.Bold)
            }
        }
        is SteamInstallRefusal -> Text(plan.reason, color = MaterialTheme.colorScheme.error)
        null -> Text("This game has no files to install.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Progress(state: InstallState.Running, model: SteamDetailsModel) {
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
    OutlinedButton(onClick = { model.cancel() }) { Text("Cancel download") }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(.6f))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Finished(state: InstallState.Done, onBack: () -> Unit) {
    Text("Installed in ${DownloadFormat.duration(state.elapsedSeconds)}. The game is now in your Steam tab, ready to play.")
    if (state.note.isNotEmpty()) Text(state.note, color = Color(0xFFE8B84A))
    Button(onClick = onBack) { Text("Back to the library") }
}

@Composable
private fun Failure(message: String, model: SteamDetailsModel) {
    Text(message, color = MaterialTheme.colorScheme.error)
    TextButton(onClick = { model.dismissFailure() }) { Text("Dismiss") }
}
