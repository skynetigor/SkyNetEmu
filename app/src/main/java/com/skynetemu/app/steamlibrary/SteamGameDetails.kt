package com.skynetemu.app.steamlibrary

import com.skynetemu.app.steam.SteamErrors
import com.winlator.cmod.ui.library.LibraryMenuRow
import com.winlator.cmod.ui.library.LibraryMenu
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.launch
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

/** What the page adds to a [SteamWay]: read from its shortcut and the registry, in the background. */
class WayInfo(val needsSignIn: Boolean, val note: String?)

/**
 * The state behind the page of one Steam game: what of it is on the device ([SteamGameLibrary]), Steam's data for it, and what can be installed. The downloads are the download
 * center's. The library has read the game already, so the page can draw it at once; everything here corrects or adds to that.
 */
class SteamDetailsModel(private val context: Context, val appId: Long, val name: String, knownPlatforms: List<String>) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-details").apply { isDaemon = true } }
    private val copiesWorker = Executors.newSingleThreadExecutor { Thread(it, "steam-copies").apply { isDaemon = true } }
    private val library: File = SteamPaths.APP_LIBRARY
    val load = MutableStateFlow<DetailsLoad>(DetailsLoad.Loading)
    /** Platforms to offer before Steam's own data arrives. */
    private val platformsAtFirst: List<String> = knownPlatforms
    /** Whether the device was looked at since the page opened: until then "not installed" is not known. */
    val checked = MutableStateFlow(SteamGameLibrary.games.value.containsKey(appId))
    /** By [SteamWay.id] and version, as [infoKey]. */
    val info = MutableStateFlow<Map<String, WayInfo>>(emptyMap())
    val signedIn = MutableStateFlow(true)
    /** Files of a download that was cancelled before the app kept a record of it: nothing says what they are, so they can only be deleted. */
    val leftover = MutableStateFlow<File?>(null)
    @Volatile private var closed = false

    init { refresh() }

    fun infoKey(version: SteamVersion, way: SteamWay) = version.key + "|" + way.id

    fun refresh() {
        load.value = DetailsLoad.Loading
        worker.execute {
            try {
                val session = SteamLibraryHub.acquire(context)
                try {
                    val info = session.appInfo(appId) ?: throw IOException("Steam has no data for this game.")
                    val owned = try { session.ownedAppIds() } catch (e: IOException) { null }
                    // Steam's start options say which of the installed files are the game's programs.
                    if (SteamGameLibrary.learn(context, info)) reload()
                    SteamUpdates.check(context, listOf(info), owned)
                    if (!closed) load.value = DetailsLoad.Ready(info, SteamInstallPlanner.platforms(info).ifEmpty { platformsAtFirst }, owned,
                        SteamPlatformChoice.linuxHasSetup(context, appId), SteamVersions.profile(context, appId))
                    for (game in SteamUninstaller.copies(library, appId)) if (!closed) SteamUpdates.of(SteamUpdates.available.value, game)?.let { SteamUpdates.size(context, it) }
                } finally {
                    SteamLibraryHub.release()
                }
            } catch (e: IOException) {
                SteamErrors.report(SteamErrors.PAGE, e, appId, listOf(name))
                if (!closed) load.value = DetailsLoad.Failed(e.message ?: "Steam could not be reached.")
            } catch (e: RuntimeException) {
                SteamErrors.report(SteamErrors.PAGE, e, appId, listOf(name))
                if (!closed) load.value = DetailsLoad.Failed("Steam could not be reached.")
            }
        }
    }

    /**
     * Reads again what is installed. A new game's Windows shortcut comes a little later (its environment is made first), so this looks again until the default can be played or
     * there is a reason why not.
     */
    fun reload() {
        if (closed) return
        copiesWorker.execute {
            for (attempt in 0 until 90) {
                if (closed) return@execute
                signedIn.value = com.skynetemu.app.steamaccount.SteamAccounts.account(context) != null
                var game = SteamGameLibrary.reload(context)[appId]
                if (SteamGameLibrary.findOut(context, appId)) game = SteamGameLibrary.reload(context)[appId]
                checked.value = true
                info.value = game?.versions.orEmpty().flatMap { v -> v.ways.map { w -> infoKey(v, w) to WayInfo(SteamGameLibrary.needsSignIn(context, w), SteamGameLibrary.note(context, w)) } }.toMap()
                leftover.value = (load.value as? DetailsLoad.Ready)?.let { SteamUnfinished.leftover(library, appId, it.info.installDir) }
                val way = game?.default?.defaultWay ?: return@execute
                if (way.setup != null || way.problem != null) return@execute
                // Reading the shortcuts made the one of a Linux game, unless the device has no Linux environment yet: it is made now.
                if (way.platform == SteamPlatforms.LINUX && way.comesByItself) {
                    val state = SteamSetups.state(appId, way)
                    if (state?.failure != null) return@execute
                    if (state == null) return@execute SteamSetups.make(context, game, way) { reload() }
                }
                Thread.sleep(2000)
            }
            // The page still says that the game is being got ready.
            val way = SteamGameLibrary.games.value[appId]?.default?.defaultWay
            if (way != null && SteamSetups.state(appId, way) == null) SteamErrors.report(SteamErrors.PAGE, "never_ready", "platform=" + way.platform, appId)
        }
    }

    fun deleteLeftover() {
        val folder = leftover.value ?: return
        leftover.value = null
        copiesWorker.execute { folder.deleteRecursively() }
        reload()
    }

    /** What installing [offer] would do on each platform. Reads the storage: off the main thread. */
    fun plans(ready: DetailsLoad.Ready, offer: SteamOffer): Map<String, SteamPlanResult> {
        // The Steam client of a Linux container can have the game too: the app's list keeps one main copy per game, so ours becomes a further one.
        val steam = com.skynetemu.app.platform.AppPlatforms.steam().containers().find(com.winlator.cmod.container.ContainerManager(context))
        val client = steam?.let { com.winlator.cmod.linux.LinuxSteamGames.game(it, appId.toString()) }?.takeIf { it.library != library }
        return offer.choices.mapValues { (platform, choice) -> SteamInstallPlanner.plan(ready.info, platform, choice, "english", ready.owned, library, mainTaken = client != null) }
    }

    /** What Steam's own file list says about a plan: the platforms its files have a program for, and their size. Null when the list cannot be had. Blocks on the network. */
    fun included(ready: DetailsLoad.Ready, plan: SteamInstallPlan): Included? {
        val folder = File(context.cacheDir, "steam-file-lists/$appId")
        return try {
            val session = SteamLibraryHub.acquire(context)
            val list = try {
                session.fileList(DepotEngine.DepotRequest(appId.toInt(), plan.platform, plan.branch, plan.language, plan.picks.map { it.depot.toInt() }, plan.picks.map { it.manifest.toLong() }, folder, 0))
            } finally { SteamLibraryHub.release() }
            Included(SteamPlatforms.complete(SteamPlatforms.find(list.names, SteamStart.of(ready.info), ready.profile?.executables(com.winlator.cmod.gameprofile.GameProfile.Platform.WINDOWS).orEmpty(),
                ready.profile?.executables(com.winlator.cmod.gameprofile.GameProfile.Platform.LINUX).orEmpty(), plan.branch), plan.files.keys, SteamPlatforms.ownDepots(ready.info)).map { it.platform }, list.bytes)
        } catch (e: IOException) {
            android.util.Log.w("SteamDetails", "No file list for $appId: ${e.message}")
            SteamErrors.report(SteamErrors.PAGE, e, appId, listOf(name))
            null
        } finally {
            folder.deleteRecursively()
        }
    }

    class Included(val platforms: List<String>, val bytes: Long)

    fun start(plan: SteamInstallPlan) { SteamDownloads.start(context, plan) }

    fun freeBytes(): Long {
        var check: File? = library
        while (check != null && !check.exists()) check = check.parentFile
        return check?.usableSpace ?: 0
    }

    override fun close() {
        closed = true
        worker.shutdown()
        // Not interrupted: what is being read or deleted ends properly, and a reload stops by itself when it sees that the page is closed.
        copiesWorker.shutdown()
    }
}

/** What the page asks of the app around it, for the shortcut that runs the selected version and platform. */
interface SteamPageActions {
    fun play(shortcut: Shortcut)
    fun settings(shortcut: Shortcut)
    fun saves(shortcut: Shortcut)
    fun environment(shortcut: Shortcut)
    fun folder(folder: File, shortcut: Shortcut?)
    fun delete(files: InstalledSteamGame)
    fun back()
}

/** The page of a Steam game: play it, choose version and platform, change their settings, install and delete versions. Every way to a Steam game leads here. */
class SteamGameDetailFragment : Fragment(), SteamPageActions {
    private var model: SteamDetailsModel? = null
    private var launching = false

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
            setContent { WinZTheme { SteamGamePage(m, this@SteamGameDetailFragment) } }
            post { applyChrome() }
        }
    }

    override fun play(shortcut: Shortcut) {
        if (launching) return
        launching = true
        SteamGameShortcuts.launch(requireActivity(), shortcut)
    }

    override fun settings(shortcut: Shortcut) = com.winlator.cmod.ui.shortcut.ShortcutSettingsComposeDialog.show(this, shortcut) { model?.reload() }

    override fun saves(shortcut: Shortcut) = com.winlator.cmod.ui.library.GameSavesComposeDialog.show(this, shortcut)

    override fun environment(shortcut: Shortcut) {
        if (launching) return
        launching = true
        com.winlator.cmod.GameDetailFragment.launchContainer(requireActivity(), shortcut)
    }

    override fun folder(folder: File, shortcut: Shortcut?) {
        val container = shortcut?.container ?: com.winlator.cmod.container.ContainerManager(requireContext()).containers.firstOrNull()
        if (container == null) android.widget.Toast.makeText(requireContext(), folder.path, android.widget.Toast.LENGTH_LONG).show()
        else (activity as? MainActivity)?.showFileManager(folder, container)
    }

    override fun delete(files: InstalledSteamGame) = SteamGameShortcuts.confirmAndDelete(requireContext(), null, files) { model?.reload() }

    override fun back() { parentFragmentManager.popBackStack() }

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
        launching = false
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

private val Faint = Color.White.copy(.65f)
private val Amber = Color(0xFFE8B84A)

private fun megabytes(bytes: Long): String = DownloadFormat.size(bytes)

@Composable
private fun SteamGamePage(model: SteamDetailsModel, actions: SteamPageActions) {
    val context = LocalContext.current
    val load by model.load.collectAsState()
    val games by SteamGameLibrary.games.collectAsState()
    val game = games[model.appId]
    val checked by model.checked.collectAsState()
    val queue by DownloadCenter.entries.collectAsState()
    val downloads = queue.filter { e -> (e.task as? SteamDownloadTask)?.plan?.appId == model.appId && e.state !== DownloadState.Cancelled && e.state !is DownloadState.Done }
    val leftover by model.leftover.collectAsState()
    var installing by rememberSaveable { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    // A download that ended changes what is installed.
    val stage = queue.filter { it.itemKey == model.appId.toString() }.map { it.id to it.state::class }
    LaunchedEffect(stage, load) { model.reload() }
    val art by produceState<Bitmap?>(null, model.appId) { value = withContext(Dispatchers.IO) { SteamArt.cover(context, model.appId) } }
    BackHandler { if (signingIn) signingIn = false else if (installing) installing = false else actions.back() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        art?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.93f), Color.Black.copy(.72f), Color.Black.copy(.35f)))))
        // A tablet or wide window: the panel on the left, from the top (it does not move when it grows). A narrow or short one (a phone): the panel under the back button, scrolling.
        val compact = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp < 600 || it.screenHeightDp < 480 }
        Column(
            (if (compact) Modifier.align(Alignment.TopStart).padding(start = 12.dp, end = 12.dp, top = 68.dp, bottom = 12.dp)
            else Modifier.align(Alignment.TopStart).padding(start = 78.dp, end = 24.dp, top = 24.dp, bottom = 24.dp))
                .widthIn(max = 590.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
        ) {
            Surface(shape = RoundedCornerShape(20.dp), color = Color.Black.copy(.5f), border = BorderStroke(1.dp, Color.White.copy(.16f)), contentColor = Color.White) {
                Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (installing) "Install ${model.name}" else model.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (game != null && !installing) IconButton(onClick = { SteamGameLibrary.setFavourite(context, game.appId, !game.favourite) }) {
                            Icon(if (game.favourite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, if (game.favourite) "Remove from favourites" else "Add to favourites")
                        }
                    }
                    when {
                        installing -> SteamInstallChoice(model, load, stage to game) { installing = false }
                        game != null -> InstalledGame(model, game, downloads, actions, onSignIn = { signingIn = true })
                        downloads.isNotEmpty() -> downloads.forEach { DownloadBlock(it) }
                        !checked -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        else -> SteamInstallChoice(model, load, stage) {}
                    }
                    if (leftover != null && !installing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("There are files of an earlier, cancelled download.", Modifier.weight(1f), color = Amber)
                        OutlinedButton(onClick = { model.deleteLeftover() }) { Text("Delete them") }
                    }
                    if ((game != null || downloads.isNotEmpty()) && !installing) {
                        HorizontalDivider(color = Color.White.copy(.16f))
                        TextButton(onClick = { installing = true }) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(20.dp)); Spacer(Modifier.size(8.dp)); Text("Install another version")
                        }
                    }
                }
            }
        }
        // After the panel, so that a controller finds the panel's Play first.
        Surface(
            onClick = { if (installing) installing = false else actions.back() },
            modifier = Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 16.dp).size(44.dp),
            shape = RoundedCornerShape(12.dp), color = Color.Black.copy(.62f), contentColor = Color.White, border = BorderStroke(1.dp, Color.White.copy(.16f)),
        ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.ArrowBack, "Back", Modifier.size(24.dp)) } }
        if (signingIn) SignIn { signingIn = false; SteamSetups.forget(model.appId); model.reload(); if (load is DetailsLoad.Failed) model.refresh() }
    }
}

/** The sign-in over the page; it goes away by itself when the person is signed in, and the page is as it was. */
@Composable
private fun SignIn(onClose: () -> Unit) {
    val context = LocalContext.current
    val signIn = remember { com.skynetemu.app.steamaccount.SteamAccounts.newModel(context).also { it.start() } }
    DisposableEffect(signIn) {
        val subscription = signIn.observe {
            if (it is com.skynetemu.app.steamaccount.SignInState.SignedIn && it.check !is com.skynetemu.app.steamaccount.CheckState.Checking) { SteamTab.enter(context); onClose() }
        }
        onDispose { subscription.close(); signIn.close() }
    }
    com.skynetemu.app.steamaccount.SteamSignInPanel(signIn, onClose = onClose)
}

/**
 * The game when something of it is installed. One Play button that starts what is selected; the page opens with the default selected. What else can be done with a version is in
 * its row: the platforms to run it on, when there is a choice, and a menu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.InstalledGame(model: SteamDetailsModel, game: SteamGame, downloads: List<DownloadEntry>, actions: SteamPageActions, onSignIn: () -> Unit) {
    val context = LocalContext.current
    var versionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var wayId by rememberSaveable { mutableStateOf<String?>(null) }
    val version = game.version(versionKey) ?: game.default
    val way = version.way(wayId) ?: version.defaultWay
    val setups by SteamSetups.states.collectAsState()
    val setup = setups[SteamSetups.key(game.appId, way)]
    val infos by model.info.collectAsState()
    val info = infos[model.infoKey(version, way)]
    val signedIn by model.signedIn.collectAsState()
    var savesNote by remember { mutableStateOf<(() -> Unit)?>(null) }
    val scope = rememberCoroutineScope()
    val known by SteamUpdates.available.collectAsState()
    val swapWaits by SteamUpdates.waiting.collectAsState()

    /** Runs [then] with the selection's shortcut, which is made first when the platform is used for the first time. */
    fun withSetup(then: (Shortcut) -> Unit) {
        val path = way.setup?.path
        if (path != null) scope.launch { withContext(Dispatchers.IO) { SteamGameLibrary.shortcut(context, path) }?.let(then) ?: model.reload() }
        else SteamSetups.make(context, game, way) { made -> SteamGameLibrary.shortcut(context, made)?.let { s -> model.reload(); if ((context as? android.app.Activity)?.isFinishing != true) then(s) } }
    }
    fun play() {
        // Linux and Windows programs save in different places; the Windows environments share one.
        val other = game.versions.flatMap { it.ways }.any { (it.setup?.lastRunAt ?: 0) > 0 && (it.platform == SteamPlatforms.LINUX) != (way.platform == SteamPlatforms.LINUX) }
        if (other && version.ways.none { (it.setup?.lastRunAt ?: 0) > 0 && (it.platform == SteamPlatforms.LINUX) == (way.platform == SteamPlatforms.LINUX) }) savesNote = { withSetup(actions::play) }
        else withSetup(actions::play)
    }

    val busy = setup != null && setup.failure == null
    val waiting = way.comesByItself && way.id == game.default.defaultWay.id && version === game.default && setup == null
    val problem = setup?.failure ?: way.problem
    val blocked = info?.needsSignIn == true && !signedIn
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (com.winlator.cmod.ui.GamepadNavigation.inUse.value) runCatching { playFocus.requestFocus() } }
    Button(
        onClick = { if (blocked) onSignIn() else play() }, enabled = !busy && !waiting && (problem == null || blocked),
        modifier = Modifier.fillMaxWidth().height(56.dp).focusRequester(playFocus), shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black, disabledContainerColor = Color.White.copy(.25f), disabledContentColor = Color.White.copy(.8f)),
    ) {
        if (busy || waiting) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp) else Icon(Icons.Outlined.PlayArrow, null)
        Spacer(Modifier.size(8.dp))
        Text(if (busy) setup!!.text else if (waiting) "Getting it ready to play…" else if (blocked) "Sign in to play" else "Play", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OsIcon(way.platform); Spacer(Modifier.size(8.dp))
        Text("${version.label} on ${way.label}", Modifier.weight(1f), color = Faint)
    }
    if (problem != null) {
        Text(problem, color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = {
            if (setup?.failure != null) { SteamSetups.forget(SteamSetups.key(game.appId, way)); withSetup(actions::play) }
            else { way.files?.let { com.skynetemu.app.platform.SteamWindowsGames.problems.value -= it.key }; model.reload() }
        }) { Text("Try again") }
    }

    val updates = version.files.mapNotNull { SteamUpdates.of(known, it) }.filter { u -> downloads.none { it.id == SteamDownloads.id(u.appId, u.copyId) } }
    if (updates.isNotEmpty()) UpdateOffer(version, updates, waits = updates.any { it.key in swapWaits }) { updates.forEach(model::start) }

    SectionTitle("Version")
    for (v in game.versions) {
        val selected = v.key == version.key
        VersionRow(
            v, selected, choice = game.versions.size > 1, default = v.key == game.default.key, update = v.files.any { SteamUpdates.of(known, it) != null },
            way = way.takeIf { selected }, onSelect = { if (!selected) { versionKey = v.key; wayId = null } }, onWay = { wayId = it.id },
        ) { anchor, close ->
            VersionMenu(
                anchor, version, way, blocked, isDefault = version.key == game.default.key && way.id == version.defaultWay.id, canConfigure = !busy && !waiting && way.problem == null, close,
                onMakeDefault = { SteamGameLibrary.makeDefault(context, game.appId, version.key, way.id) }, onConfigure = { withSetup(actions::settings) }, onSaves = { withSetup(actions::saves) },
                onFolder = { files -> scope.launch { actions.folder(files.folder, way.setup?.let { s -> withContext(Dispatchers.IO) { SteamGameLibrary.shortcut(context, s.path) } }) } },
                onEnvironment = { withSetup(actions::environment) }, onWithoutSteam = { withSetup(actions::play) }, onDelete = actions::delete, onRemoved = { wayId = null; model.reload() },
            )
        }
    }
    downloads.forEach { DownloadBlock(it) }
    if (problem == null && way.setup == null && !busy && !waiting) Text("${way.label} is set up the first time you play or open its settings.", style = MaterialTheme.typography.bodySmall, color = Faint)
    info?.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Amber) }

    savesNote?.let { go ->
        AlertDialog(
            onDismissRequest = { savesNote = null }, title = { Text("${way.label} keeps its own saves") },
            text = { Text("Your progress from ${if (way.platform == SteamPlatforms.LINUX) "Windows" else "Linux"} may not be there: the two keep saves in different places. Nothing is lost, and you can switch back at any time.") },
            confirmButton = { TextButton(onClick = { savesNote = null; go() }) { Text("Play") } }, dismissButton = { TextButton(onClick = { savesNote = null }) { Text("Cancel") } },
        )
    }
}

/** A newer build of what is installed. The game can be played until it is there, so Play stays the first button. */
@Composable
private fun UpdateOffer(version: SteamVersion, updates: List<SteamInstallPlan>, waits: Boolean, onUpdate: () -> Unit) {
    val bytes = updates.map { it.update?.downloadBytes ?: 0 }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primary.copy(.16f), contentColor = Color.White, border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(.6f)), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(if (waits) "Update downloaded" else "Update available", fontWeight = FontWeight.SemiBold)
                Text(
                    if (waits) "It is put in place when the running game is closed."
                    else "Build ${version.buildId} to ${updates.maxOf { it.buildId }}" + if (bytes.all { it > 0 }) " · downloads ${megabytes(bytes.sum())}" else "",
                    style = MaterialTheme.typography.bodySmall, color = Faint,
                )
            }
            if (!waits) Button(onClick = onUpdate, shape = RoundedCornerShape(12.dp)) { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.size(8.dp)); Text("Update") }
        }
    }
}

@Composable
private fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(.72f))

@Composable
private fun OsIcon(platform: String, size: androidx.compose.ui.unit.Dp = 20.dp) =
    Icon(androidx.compose.ui.res.painterResource(if (platform == SteamPlatforms.LINUX) com.winlator.cmod.R.drawable.library_os_linux else com.winlator.cmod.R.drawable.library_os_windows),
        null, Modifier.size(size), tint = Color.Unspecified)

/**
 * An installed version. The selected one shows its platforms, of which [way] is the selected one. Its menu acts on what is selected on the page, so opening it selects the
 * version. [choice] is false when the game has no other version; [default] marks the one Play starts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionRow(version: SteamVersion, selected: Boolean, choice: Boolean, default: Boolean, update: Boolean, way: SteamWay?, onSelect: () -> Unit, onWay: (SteamWay) -> Unit, menuItems: @Composable (anchor: Rect, close: () -> Unit) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Surface(onClick = onSelect, shape = RoundedCornerShape(14.dp), color = Color.White.copy(if (selected) .16f else .06f), contentColor = Color.White, modifier = Modifier.fillMaxWidth(),
        border = if (selected && choice) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null) {
        val platforms = selected && version.ways.size > 1
        Column {
            Row(Modifier.padding(start = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (choice) RadioButton(selected, onClick = null, Modifier.padding(10.dp)) else Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(version.label, Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (default && choice) { Spacer(Modifier.size(8.dp)); Icon(Icons.Outlined.Star, null, Modifier.size(16.dp), tint = Amber); Text(" Default", style = MaterialTheme.typography.labelMedium, color = Amber) }
                    }
                    Text(listOfNotNull(version.ways.joinToString(", ") { it.label }.takeIf { !platforms }, version.bytes.takeIf { it > 0 }?.let(::megabytes), version.buildId.takeIf { it > 0 }?.let { "build $it" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = Faint)
                    if (update) Text("Update available", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { onSelect(); menu = true }, modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) { Icon(Icons.Outlined.MoreVert, "More for ${version.label}") }
                if (menu) menuItems(anchor) { menu = false }
            }
            if (platforms) Row(Modifier.padding(start = 18.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Run on", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.labelLarge, color = Color.White.copy(.72f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (w in version.ways) FilterChip(
                        selected = w.id == way?.id, onClick = { onWay(w) }, label = { Text(w.label) }, leadingIcon = { OsIcon(w.platform, 16.dp) },
                        trailingIcon = if (default && w.id == version.defaultWay.id) ({ Icon(Icons.Outlined.Star, "Default", Modifier.size(16.dp), tint = Amber) }) else null,
                    )
                }
            }
        }
    }
}

/** What can be done with the selected [version] on the selected platform. */
@Composable
private fun VersionMenu(
    anchor: Rect, version: SteamVersion, way: SteamWay, blocked: Boolean, isDefault: Boolean, canConfigure: Boolean, close: () -> Unit,
    onMakeDefault: () -> Unit, onConfigure: () -> Unit, onSaves: () -> Unit,
    onFolder: (InstalledSteamGame) -> Unit, onEnvironment: () -> Unit, onWithoutSteam: () -> Unit, onDelete: (InstalledSteamGame) -> Unit, onRemoved: () -> Unit,
) {
    val context = LocalContext.current
    LibraryMenu(anchor, close) { firstAction ->
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            @Composable
            fun Item(icon: ImageVector, text: String, modifier: Modifier = Modifier, enabled: Boolean = true, action: () -> Unit) = LibraryMenuRow(icon, text, modifier, enabled) { close(); action() }
            val first = Modifier.focusRequester(firstAction)
            if (!isDefault) Item(Icons.Outlined.StarBorder, "Make default", first, action = onMakeDefault)
            Item(Icons.Outlined.Settings, "Configure", if (isDefault) first else Modifier, canConfigure, onConfigure)
            if (way.setup != null) Item(Icons.Outlined.FolderOpen, "Enter container", action = onEnvironment)
            if (way.setup != null) Item(Icons.Outlined.Save, "Saves", action = onSaves)
            way.files?.let { files -> Item(Icons.Outlined.Storage, "Game folder") { onFolder(files) } }
            // What the app does with a Windows game when nobody is signed in: it works for games that do not ask for Steam.
            if (blocked && way.platform != SteamPlatforms.LINUX) Item(Icons.Outlined.PlayArrow, "Start without Steam", action = onWithoutSteam)
            if (way.setup != null && (way.setup.own || way.id != way.platform)) Item(Icons.Outlined.RemoveCircleOutline, "Remove \"${way.label}\"…") {
                android.app.AlertDialog.Builder(context).setTitle("Remove ${way.label}?")
                    .setMessage("Only this setup and its settings are removed. The game's files and the other platforms stay.")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Remove") { _, _ -> SteamGameLibrary.shortcut(context, way.setup.path)?.remove(context); onRemoved() }.show()
            }
            // One entry for a version with one set of files, else one for each: they can be deleted apart.
            for (files in version.files) Item(
                Icons.Outlined.DeleteOutline,
                if (version.files.size == 1) "Delete ${version.label}…" else "Delete ${version.label} for ${SteamPlatforms.label(files.platform)} (${megabytes(files.sizeOnDisk)})…",
            ) { onDelete(files) }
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

/** Choosing what to install: the version first, then a platform only when Steam has the platforms in separate downloads. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SteamInstallChoice(model: SteamDetailsModel, load: DetailsLoad, revision: Any, onStarted: () -> Unit) {
    val ready = when (load) {
        DetailsLoad.Loading -> return Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text("Asking Steam about this game…")
        }
        is DetailsLoad.Failed -> {
            Text(load.message, color = MaterialTheme.colorScheme.error)
            return OutlinedButton(onClick = { model.refresh() }) { Text("Try again") }
        }
        is DetailsLoad.Ready -> load
    }
    val offers = remember(ready) { SteamVersions.offers(ready.info, ready.profile, ready.platforms) }
    var offer by remember(ready) { mutableStateOf(offers.firstOrNull()) }
    var platform by remember(ready) { mutableStateOf(SteamPlatformChoice.preselect(ready.platforms, ready.linuxHasSetup)) }
    var menu by remember { mutableStateOf(false) }
    val chosen = offer ?: return Text("This game has no files to install.", color = MaterialTheme.colorScheme.error)
    // What it would do depends on what is installed and downloading ([revision]).
    val planned by produceState<Pair<SteamOffer, Map<String, SteamPlanResult>>?>(null, chosen, revision) { value = chosen to withContext(Dispatchers.IO) { model.plans(ready, chosen) } }
    val plans = planned?.takeIf { it.first === chosen }?.second

    SectionTitle("Version")
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = offers.size > 1) { Text(chosen.label); if (offers.size > 1) Icon(Icons.Outlined.ArrowDropDown, null) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            com.winlator.cmod.ui.GamepadNavigation.Bind()
            offers.forEach { o -> DropdownMenuItem(text = { Text(o.label) }, onClick = { offer = o; menu = false }) }
        }
    }
    if (plans == null) return Text("Checking…")
    fun files(plan: SteamPlanResult?) = when (plan) { is SteamInstallPlan -> plan.files; is SteamAlreadyInstalled -> plan.copy.manifests; else -> null }
    val separate = plans.values.mapNotNull(::files).distinct().size > 1
    val selected = platform.takeIf { it in plans } ?: plans.keys.first()
    val plan = plans[selected]
    val included by produceState<Pair<SteamOffer, SteamDetailsModel.Included?>?>(null, chosen, separate) {
        value = chosen to if (separate || plan !is SteamInstallPlan) null else withContext(Dispatchers.IO) { model.included(ready, plan) }
    }
    val list = included?.takeIf { it.first === chosen }?.second
    val games by SteamGameLibrary.games.collectAsState()
    if (separate) {
        SectionTitle("Download for")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((p, result) in plans.toSortedMap()) FilterChip(selected = p == selected, onClick = { platform = p }, leadingIcon = { OsIcon(p, 16.dp) },
                label = { Text(SteamPlatforms.label(p) + if (result is SteamAlreadyInstalled) " · installed" else "") })
        }
        SteamPlatformChoice.note(selected, ready.platforms, ready.linuxHasSetup)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Faint) }
    } else {
        val here = (plan as? SteamAlreadyInstalled)?.let { p -> games[model.appId]?.versions?.firstOrNull { v -> v.files.any { it.copyId == p.copy.copyId } }?.ways?.map { it.platform } }
        val names = list?.platforms ?: here ?: plans.keys.toList()
        if (names.isNotEmpty()) Text((if (names.size > 1) "One download for " else "For ") + SteamPlatforms.sorted(names).joinToString(", ") { SteamPlatforms.label(it) } + ".")
    }
    val download = (plan as? SteamInstallPlan)?.let { DownloadCenter.entry(SteamDownloads.id(it.appId, it.copyId)) }?.takeIf { it.state.active || it.resumable }
    when {
        plan is SteamAlreadyInstalled -> Text("This version is installed." + if (separate) "" else " Its platforms are on the game's page.")
        download != null -> Text("This version is being downloaded.")
        plan is SteamInstallPlan -> {
            val sized = plan.sized(list?.bytes ?: 0)
            val free = model.freeBytes()
            Text((if (plan.downloadBytes > 0) "Download ${megabytes(plan.downloadBytes)}, " else "") + (if (sized.installBytes > 0) "${megabytes(sized.installBytes)} on disk, " else "") + "${megabytes(free)} free.")
            // Only a copy that follows the public version is behind it; the others are what they are on purpose.
            if (plan.branch == SteamUpdateRules.BRANCH && plan.versionLabel.isEmpty() && games[model.appId]?.versions.orEmpty().any { v -> v.files.any { it.platform == plan.platform && SteamUpdateRules.follows(it) } })
                Text("You have an older build of this version. To replace it, go back and choose Update. This keeps both.", style = MaterialTheme.typography.bodySmall, color = Amber)
            Text(if (plan.copyId.isEmpty()) "Installs to SkyNetEmu/SteamLibrary." else "Takes its own space next to what is installed, and shares the game's saves.", style = MaterialTheme.typography.bodySmall, color = Faint)
            val installFocus = remember { FocusRequester() }
            // With a controller the primary action has the focus, so A installs.
            LaunchedEffect(plan) { if (com.winlator.cmod.ui.GamepadNavigation.inUse.value) runCatching { installFocus.requestFocus() } }
            Button(onClick = {
                // One download for every platform starts on the one it is known to work on; the file list says whether that is really there.
                val target = if (separate) plan else SteamPlatformChoice.preselect(list?.platforms?.map(SteamPlatforms::depotPlatform)?.distinct()?.filter { it in plans } ?: plans.keys.toList(), ready.linuxHasSetup)
                    .let { plans[it] as? SteamInstallPlan } ?: plan
                model.start(target.sized(list?.bytes ?: 0)); onStarted()
            }, modifier = Modifier.fillMaxWidth().height(52.dp).focusRequester(installFocus), shape = RoundedCornerShape(12.dp)) {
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
