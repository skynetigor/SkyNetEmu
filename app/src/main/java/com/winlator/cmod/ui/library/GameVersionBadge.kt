package com.winlator.cmod.ui.library

import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.PreferenceManager
import com.winlator.cmod.R

internal const val SHOW_GAME_VERSION_BADGES = "show_game_version_badges"
private val badgeVersionPattern = Regex("""^[vV]?([0-9]+\.[0-9]+\.[0-9]+)""")

@Composable
internal fun rememberShowGameVersionBadges(): Boolean {
    val prefs = PreferenceManager.getDefaultSharedPreferences(LocalContext.current)
    var show by remember(prefs) { mutableStateOf(prefs.getBoolean(SHOW_GAME_VERSION_BADGES, true)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SHOW_GAME_VERSION_BADGES || key == null) {
                show = prefs.getBoolean(SHOW_GAME_VERSION_BADGES, true)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        show = prefs.getBoolean(SHOW_GAME_VERSION_BADGES, true)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return show
}

@Composable
internal fun GameVersionBadge(version: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    val label = remember(version) {
        badgeVersionPattern.find(version.trimStart())?.groupValues?.get(1)
    } ?: return
    val description = stringResource(R.string.game_version_description, label)
    val labelStyle = MaterialTheme.typography.labelSmall
    Surface(
        modifier = modifier.widthIn(max = 150.dp).semantics { contentDescription = description },
        shape = RoundedCornerShape(6.dp),
        color = Color(0xDD111827),
        border = BorderStroke(1.dp, Color.White.copy(.30f))
    ) {
        Text(
            label,
            Modifier.padding(horizontal = if (compact) 4.dp else 7.dp, vertical = if (compact) 1.dp else 2.dp),
            color = Color.White,
            style = if (compact) labelStyle.copy(fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.sp) else labelStyle,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
