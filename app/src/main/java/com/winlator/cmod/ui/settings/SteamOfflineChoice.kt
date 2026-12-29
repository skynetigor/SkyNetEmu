package com.winlator.cmod.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The offline mode of a game that uses the app's own Steam sign-in, the same on Linux and Windows. */
@Composable
internal fun SteamOfflineChoice(offline: Boolean, onChange: (Boolean) -> Unit) {
    SettingToggle("Offline mode", offline, onChanged = onChange)
    Text(
        "On: the game starts without going online on Steam, so a game on another device of yours keeps running. Achievements and cloud saves wait for the next online " +
            "start. Needs one online start first. Without internet the game starts offline by itself.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
    )
}
