package com.winlator.cmod.ui.library

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.winlator.cmod.ui.GamepadNavigation

/** The panel of a game's menu, below [anchor] (in the window's coordinates) as far as there is room. With a controller the row that has `firstAction` gets the focus. */
@Composable
internal fun LibraryMenu(anchor: Rect, close: () -> Unit, content: @Composable ColumnScope.(firstAction: FocusRequester) -> Unit) {
    val density = LocalDensity.current
    val view = LocalView.current
    val location = remember { IntArray(2) }
    view.getLocationInWindow(location)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GamepadNavigation.Bind()
        val firstAction = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            if (GamepadNavigation.inUse.value) firstAction.requestFocus()
        }
        BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.padding(12.dp)) {
            var panelHeight by remember { mutableIntStateOf(0) }
            val width = minOf(360.dp, maxWidth)
            val x = with(density) { (anchor.left - location[0]).toDp().coerceIn(0.dp, (maxWidth - width).coerceAtLeast(0.dp)) }
            val y = with(density) { (anchor.bottom - location[1]).toDp().coerceIn(0.dp,
                (maxHeight - panelHeight.toDp()).coerceAtLeast(0.dp)) }
            Surface(
                modifier = Modifier.width(width).offset { IntOffset(with(density) { x.roundToPx() }, with(density) { y.roundToPx() }) }
                    .pointerInput(Unit) { detectTapGestures { } }
                    .onGloballyPositioned { panelHeight = it.size.height },
                shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp
            ) {
                Column(Modifier.heightIn(max = maxHeight)) { content(firstAction) }
            }
        }
    }
}

/** One action of a [LibraryMenu]. */
@Composable
internal fun LibraryMenuRow(icon: ImageVector, text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).then(modifier), enabled = enabled) {
        Icon(icon, null); Spacer(Modifier.width(16.dp))
        Text(text, Modifier.weight(1f))
    }
}
