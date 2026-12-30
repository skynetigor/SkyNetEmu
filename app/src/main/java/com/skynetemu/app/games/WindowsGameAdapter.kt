package com.skynetemu.app.games

import android.content.Context
import com.skynetemu.core.api.games.GameAdapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.ui.settings.isVkd3dEnabled
import java.io.File

/** The "DX Wrapper" setting of a start: its [wrapper] and the versions it is set to. */
class DirectXSetup(private val wrapper: String, val dxvkVersion: String = "", private val vkd3dVersion: String = "") {
    /** DXVK translates Direct3D 9 to 11. */
    val dxvk: Boolean get() = wrapper.contains("dxvk", ignoreCase = true)
    /** VKD3D translates Direct3D 12. It is a part of the DXVK wrapper. */
    val vkd3d: Boolean get() = dxvk && isVkd3dEnabled(vkd3dVersion)
    /** Direct3D is switched off. */
    val none: Boolean get() = wrapper.equals(NONE, ignoreCase = true)

    companion object {
        const val NONE = "none"
    }
}

/** A start of a Windows game: its [program] as a file of this device, and the shortcut and environment that start it. */
class WindowsGameLaunch(
    val context: Context?,
    val container: Container?,
    val shortcut: Shortcut?,
    val program: File,
    /** Arguments the shortcut's command has after the program; they come before the ones of its settings. */
    val inlineArguments: String = "",
    val directX: DirectXSetup = DirectXSetup(DirectXSetup.NONE),
) {
    /** What a person sees while the game is made ready. */
    interface Screen {
        /** What is done now, on the loading screen. */
        fun status(text: String)
        /** Something to know about this start. */
        fun note(text: String)
    }
}

/**
 * A game adapter for the Windows platform: the hooks that need the Wine session's own types. Every hook has a default that changes nothing.
 */
interface WindowsGameAdapter : GameAdapter {
    /** The folder a native ARM64 [program] starts in, or null for the program's own folder. */
    fun windowsWorkingFolder(program: File): File? = null

    /** The arguments to start the game with, given the shortcut's own [arguments] as the person typed them (the text around a change stays as it is). */
    fun windowsArguments(launch: WindowsGameLaunch, arguments: String): String = arguments

    /** Puts in place what the game needs to start with [arguments], the ones [windowsArguments] made; may download. Returns the arguments to start with. */
    fun prepareWindowsStart(launch: WindowsGameLaunch, arguments: String, screen: WindowsGameLaunch.Screen): String = arguments

    /** Adds what the game needs to [env], which already has the environment's and the shortcut's variables: theirs win. */
    fun windowsEnvironment(program: File, env: EnvVars) {}

    /** The extras a new shortcut of [program] starts with; what [extras] already has wins. */
    fun newWindowsShortcut(program: File, extras: MutableMap<String, String>) {}
}
