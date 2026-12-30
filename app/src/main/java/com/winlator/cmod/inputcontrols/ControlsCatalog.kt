package com.winlator.cmod.inputcontrols

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.app.steamlibrary.SteamGameLibrary
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.GameId
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.gameprofile.GameProfiles
import org.json.JSONObject
import java.io.File

/**
 * Which on-screen controls a game can use: the user's profiles (files), and the layouts its adapter brings ([GameAdapter.controls]), which are read
 * from the app's assets and never copied, so they are offered in that game only and cannot be changed. A clone of one is a file of the user's that
 * stays with the game.
 *
 * A choice is stored by [ControlsProfile.getKey] in the shortcut ([EXTRA]): a file's number, `game:<adapter>/<layout>`, or [OFF]; nothing means the
 * game's first layout, or for a game without layouts the choice for all games.
 */
object ControlsCatalog {
    const val EXTRA = "controlsProfile"
    /** The older extra: the profile's name, or [OFF]. Read when [EXTRA] is not there. */
    const val LEGACY_EXTRA = "inputControlsProfile"
    const val OFF = "none"
    const val GAME_PREFIX = "game:"
    const val GAMES_FOLDER = "inputcontrols/games"
    private const val ASSET = "asset:"
    private const val ICONS = "controls-icons"

    /** The adapter of the shortcut's game when it brings controls, else null. */
    @JvmStatic
    fun game(context: Context, shortcut: Shortcut?): GameAdapter? {
        val container = shortcut?.container ?: return null
        val platform = if (container.isLinux) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS
        val steam = SteamGameLibrary.gameOf(shortcut)
        val adapter = (if (steam != 0L) GameAdapters.registry.find(GameRef(platform, steamAppId = steam.toString())) else null)
            ?: ofProfile(GameProfiles.profileId(context, shortcut))
        return adapter?.takeIf { it.controls() != null }
    }

    /** The adapter of a game of the registry. */
    internal fun ofProfile(id: String): GameAdapter? =
        runCatching { GameId(id) }.getOrNull()?.let { GameAdapters.registry.find(GameRef(ProgramRoutes.LINUX, it)) }

    @JvmStatic
    fun gameById(id: String?): GameAdapter? = GameAdapters.registry.all().firstOrNull { it.id.value == id && it.controls() != null }

    /** The short name of the game a profile belongs to, or "". */
    @JvmStatic
    fun label(profile: ControlsProfile): String = gameById(profile.gameId)?.controls()?.label.orEmpty()

    /** The read-only layouts of a game, its default first. */
    @JvmStatic
    fun layouts(context: Context, game: GameAdapter?): List<ControlsProfile> =
        game?.controls()?.layouts.orEmpty().mapIndexed { i, layout -> ControlsProfile.ofGame(context, i, game!!.id.value, layout.id, layout.name) }

    /** What can be chosen in a game: its own layouts and their clones, then the profiles for any game. Null: a game with no controls of its own. */
    @JvmStatic
    fun profiles(context: Context, manager: InputControlsManager, game: GameAdapter?): List<ControlsProfile> {
        val (own, common) = manager.profiles.filter { !it.isTemplate && (it.gameId == null || it.gameId == game?.id?.value) }.partition { it.gameId != null }
        return layouts(context, game) + own + common
    }

    /** The shortcut's own choice as a key ([OFF] too), or "" when it has none. [profiles] is what the game can use. */
    @JvmStatic
    fun stored(shortcut: Shortcut, profiles: List<ControlsProfile>, game: GameAdapter?): String {
        val key = shortcut.getExtra(EXTRA)
        if (key == OFF || profiles.any { it.key == key }) return key
        val name = shortcut.getExtra(LEGACY_EXTRA)
        if (name.isEmpty() || name == OFF) return name
        val layout = game?.controls()?.layouts?.indexOfFirst { it.name == name || name in it.formerNames } ?: -1
        return (profiles.firstOrNull { it.replaces == name } ?: profiles.getOrNull(layout) ?: profiles.firstOrNull { it.name == name })?.key.orEmpty()
    }

    /** Puts [key] ("" for no choice of its own) in the shortcut; the caller saves it. */
    @JvmStatic
    fun store(shortcut: Shortcut, key: String) {
        shortcut.putExtra(EXTRA, key.ifEmpty { null })
        shortcut.putExtra(LEGACY_EXTRA, null)
    }

    /** The shortcut's choice and what its editor offers (key to label). */
    @JvmStatic
    fun options(context: Context, shortcut: Shortcut): Pair<String, LinkedHashMap<String, String>> {
        val game = game(context, shortcut)
        val profiles = profiles(context, InputControlsManager(context), game)
        val options = linkedMapOf("" to if (game != null) "Default (${profiles.first().name})" else "Default", OFF to "Off")
        for (profile in profiles) options[profile.key] = if (options.containsValue(profile.name)) "${profile.name} #${profile.id}" else profile.name
        return stored(shortcut, profiles, game) to options
    }

    // ---- icons

    @JvmStatic
    fun iconAsset(gameId: String, icon: String): String = "$ASSET$GAMES_FOLDER/$gameId/icons/$icon.png"

    @JvmStatic
    fun decodeIcon(context: Context, path: String): Bitmap? =
        if (path.startsWith(ASSET)) runCatching { context.assets.open(path.removePrefix(ASSET)).use(BitmapFactory::decodeStream) }.getOrNull()
        else BitmapFactory.decodeFile(path)

    @JvmStatic
    fun iconsFolder(context: Context, profileId: Int): File = File(File(context.filesDir, ICONS), "profile-$profileId")

    /** Gives the profile in [data] its own copies of the icons that belong to a game's layout or to another profile, so that it does not depend on either. */
    @JvmStatic
    fun ownIcons(context: Context, data: JSONObject, profileId: Int, gameId: String?) {
        val shared = File(context.filesDir, ICONS)
        val own = iconsFolder(context, profileId)
        val elements = data.optJSONArray("elements") ?: return
        for (i in 0 until elements.length()) {
            val element = elements.getJSONObject(i)
            val icon = element.optString("icon")
            val file = File(element.optString("customIconPath"))
            val target = File(own, if (icon.isNotEmpty()) "$icon.png" else file.name)
            if (icon.isNotEmpty() && gameId != null) {
                own.mkdirs()
                context.assets.open(iconAsset(gameId, icon).removePrefix(ASSET)).use { source -> target.outputStream().use { source.copyTo(it) } }
            } else if (file.path.startsWith(shared.path + "/") && file.parentFile != own) {
                own.mkdirs()
                if (!FileUtils.copy(file, target)) continue
            } else continue
            element.remove("icon")
            element.put("customIconPath", target.path)
        }
    }
}
