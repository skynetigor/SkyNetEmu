package com.skynetemu.app.session

import android.app.Activity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.perf.PerformanceSession
import com.winlator.cmod.widget.XServerRendererView

/** The session state the sidebar presenters read. Values are read when needed: the activity sets them during onCreate. */
interface SidebarHost {
    val activity: Activity
    val container: Container?
    val shortcut: Shortcut?
    val linuxSession: Boolean
    val xServerView: XServerRendererView?
    val gameProfile: GameProfiles.Effective?
    val performanceSession: PerformanceSession?

    /** The shortcut or container asks for the game window to be scaled up whatever the upscaler (Scaling: game window). */
    val gameWindowZoomConfigured: Boolean

    /** The setting [name] of this session (shortcut, else container; see [SessionSettings.sessionSetting]). */
    fun sessionSetting(name: String): String
}
