package com.skynetemu.app.games

import com.skynetemu.core.api.games.GameAdapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.linux.LinuxLaunchOptions
import java.io.File

/**
 * A game adapter for the Linux platform: the hooks that need the Linux session's own types (container, launch options), which the
 * platform-neutral [GameAdapter] cannot name. Every hook has a default that changes nothing.
 */
interface LinuxGameAdapter : GameAdapter {
    /**
     * The arguments to start [program] with, given the launch options; [runsOnFex] says the session runs it through FEX. May write files
     * the game reads (an extension). The default is the options' own arguments.
     */
    fun emulatedArguments(container: Container, program: File?, runsOnFex: Boolean, options: LinuxLaunchOptions): List<String> = options.args
}
