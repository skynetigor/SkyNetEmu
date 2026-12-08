package com.skynetemu.app.session

import android.app.Activity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.widget.XServerRendererView

/** The session state the sidebar presenters read. Values are read when needed: the activity sets them during onCreate. */
interface SidebarHost {
    val activity: Activity
    val container: Container?
    val shortcut: Shortcut?
    val linuxSession: Boolean
    val xServerView: XServerRendererView?

    /** The setting [name] of this session (shortcut, else container; see [SessionSettings.sessionSetting]). */
    fun sessionSetting(name: String): String
}
