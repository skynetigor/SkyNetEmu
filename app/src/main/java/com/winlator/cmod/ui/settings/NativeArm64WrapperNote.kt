package com.winlator.cmod.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.winlator.cmod.core.NativeArm64Wrappers

/** Tells the user which DXVK/VKD3D builds a native Windows ARM64 game can use, and why others are missing. */
@Composable
internal fun NativeArm64WrapperNote(dxvkListed: Boolean) {
    Text(
        NativeArm64Wrappers.explanation(dxvkListed),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
    )
}
