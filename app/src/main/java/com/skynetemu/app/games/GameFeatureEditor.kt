package com.skynetemu.app.games

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.api.games.GameFeature
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.ui.settings.SettingToggle
import com.winlator.cmod.ui.settings.SettingsCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The shortcut values the game features of an editor change. Each extra is "1" or absent for a switch (or a text for a choice) and is written
 * only for what the user changed, never on load. A Linux editor saves them with its other settings ([saveTo]); a Windows editor writes each
 * change at once ([persistNow]).
 */
class GameFeatureEditorState(private val shortcut: Shortcut, private val persistNow: ((String, String?) -> Unit)?) : GameFeatureValues {
    private val values = mutableStateMapOf<String, String?>()
    private val touched = LinkedHashSet<String>()

    override fun get(extra: String): String? = if (values.containsKey(extra)) values[extra] else shortcut.getExtra(extra).ifEmpty { null }

    fun set(extra: String, value: String?) {
        values[extra] = value
        touched.add(extra)
        persistNow?.invoke(extra, value)
    }

    /** Writes what the user changed into [target]. */
    fun saveTo(target: Shortcut) {
        for (extra in touched) target.putExtra(extra, values[extra])
    }
}

/** The game's features for one editor: what the adapter declares, what was read from the game, and the values being edited. */
class GameFeatureEditorModel(
    val declared: List<DeclaredGameFeature>,
    /** Null while the game is being read. */
    val loaded: List<LoadedGameFeature>?,
    val state: GameFeatureEditorState,
    private val live: GameEditorLive,
    private val refreshAction: () -> Unit,
) {
    /** The features the game offers for this program (read, and answered yes). */
    val offered: List<LoadedGameFeature> get() = loaded.orEmpty().filter { it.read != null }

    fun isOn(feature: GameFeature): Boolean = state[GameFeatureHost.enabledExtra(feature)] == "1"

    /** "Name on · Name off": the line under the category's title. */
    fun summary(): String = offered.joinToString(" · ") { it.feature.name + if (isOn(it.feature)) " on" else " off" }

    private fun setEnabled(feature: GameFeature, on: Boolean) {
        state.set(GameFeatureHost.enabledExtra(feature), if (on) "1" else null)
        if (!on) return
        for (other in GameFeatureRules.toTurnOff(feature, declared.map { it.feature }, ::isOn)) state.set(GameFeatureHost.enabledExtra(other), null)
    }

    fun envFor(declared: DeclaredGameFeature, item: LoadedGameFeature?): GameFeatureEnv {
        val feature = declared.feature
        val others = GameFeatureRules.toTurnOff(feature, this.declared.map { it.feature }, ::isOn)
        return object : GameFeatureEnv {
            override val enabled: Boolean get() = isOn(feature)
            override val support: Support? get() = if (item?.read == null) null else GameFeatureHost.supportOf(item, live, state)
            override val read: Any? get() = item?.read
            override val values: GameFeatureValues get() = state
            override val exclusionNote: String
                get() = others.firstOrNull()?.let { GameFeatureRules.turnOffNote(feature, it) } ?: ""

            override fun setEnabled(on: Boolean) = setEnabled(feature, on)
            override fun setValue(extra: String, value: String?) = state.set(extra, value)
            override fun refresh() = refreshAction()
        }
    }
}

/**
 * Loads the features of the game the editor's shortcut starts and keeps the values being edited. [programPath] is the program as the registry
 * sees it (null: no known game, nothing is offered). The game's files are read off the UI thread whenever [programPath], [profile] or [reloadKey]
 * changes; [live] is the editor's own state that decides whether a feature can run now.
 */
@Composable
fun rememberGameFeatureEditor(
    platform: PlatformId,
    programPath: String?,
    context: Context,
    container: Container,
    shortcut: Shortcut,
    profile: GameProfiles.Effective?,
    live: GameEditorLive,
    linux: Boolean,
    persistNow: ((String, String?) -> Unit)?,
    reloadKey: Any? = null,
): GameFeatureEditorModel {
    val state = remember(shortcut) { GameFeatureEditorState(shortcut, persistNow) }
    var tick by remember { mutableIntStateOf(0) }
    val declared = remember(platform, programPath) { GameFeatureHost.declared(platform, programPath) }
    val loaded by produceState<List<LoadedGameFeature>?>(null, platform, programPath, profile, reloadKey, tick) {
        value = if (declared.isEmpty()) emptyList()
        else withContext(Dispatchers.IO) { GameFeatureHost.read(declared, GameEditorBase(context, container, shortcut, profile), linux) }
    }
    return GameFeatureEditorModel(declared, loaded, state, live) { tick++ }
}

/** The "Game settings" content: one row per feature the game offers (its own card when it has one). */
@Composable
fun GameFeaturesContent(model: GameFeatureEditorModel) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (entry in model.declared) {
            val item = model.loaded?.firstOrNull { it.feature.id == entry.feature.id }
            if (model.loaded != null && item?.read == null) continue
            val env = model.envFor(entry, item)
            val card = entry.integration.card
            if (card != null) card.Content(env) else GameFeatureRow(entry.feature, entry.integration.footnote, env)
        }
    }
}

@Composable
private fun GameFeatureRow(feature: GameFeature, footnote: String, env: GameFeatureEnv) {
    val support = env.support
    SettingsCard {
        SettingToggle(
            feature.title, env.enabled,
            // A switch that is on can always be turned off, also when the game or version changed under it.
            enabled = support is Support.Supported || env.enabled,
            description = when (support) {
                null -> "Checking the game..."
                Support.Supported -> feature.description + if (env.exclusionNote.isEmpty()) "" else " " + env.exclusionNote
                is Support.Unsupported -> support.reason
            },
        ) { env.setEnabled(it) }
    }
    if (footnote.isNotEmpty())
        Text(footnote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier)
}
