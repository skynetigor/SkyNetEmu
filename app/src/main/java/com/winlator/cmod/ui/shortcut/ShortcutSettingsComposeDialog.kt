package com.winlator.cmod.ui.shortcut

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.ui.theme.WinZTheme

object ShortcutSettingsComposeDialog {
    /** [onDismiss] runs when the editor is closed (the shortcut may have been renamed by then). */
    @JvmStatic
    @JvmOverloads
    fun show(fragment: Fragment, shortcut: Shortcut, onDismiss: Runnable? = null) {
        if (shortcut.hasFixedSettings()) {
            android.widget.Toast.makeText(fragment.requireContext(),
                "This shortcut belongs to the container and cannot be changed.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = ComponentDialog(fragment.requireContext())
        dialog.show()
        val controllerInput = dialog.window?.let(com.winlator.cmod.ui.GamepadNavigation::install)
        // Another screen can take the place of the one behind the editor: when a game ends, or a notification is tapped.
        val screen = fragment.viewLifecycleOwner.lifecycle
        val closeWithScreen = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_DESTROY) dialog.dismiss() }
        screen.addObserver(closeWithScreen)
        dialog.setOnDismissListener {
            screen.removeObserver(closeWithScreen)
            controllerInput?.close()
            if (fragment is com.winlator.cmod.ShortcutsFragment && fragment.view != null) fragment.loadShortcutsList()
            onDismiss?.run()
        }
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
            decorView.setPadding(0, 0, 0, 0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            decorView.systemUiVisibility = immersiveUiFlagsV2()
        }
        dialog.setContentView(ComposeView(fragment.requireContext()).apply {
            // A Linux program has no Wine settings to edit: its own page, with the launch options.
            setContent {
                WinZTheme {
                    if (shortcut.container.isLinux) LinuxShortcutEditor(shortcut, dialog::dismiss)
                    else ShortcutEditorV2(shortcut, dialog::dismiss)
                }
            }
        })
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
}

private fun immersiveUiFlagsV2() = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
