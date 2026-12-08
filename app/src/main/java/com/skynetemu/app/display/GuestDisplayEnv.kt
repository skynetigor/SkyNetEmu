package com.skynetemu.app.display

import com.skynetemu.app.launch.linux.NoSettingsContext
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.SettingsView

/**
 * The display-related guest environment: what the guest needs to reach the display server. The launch planners ask the path's
 * display server integration for these through [LinuxDisplayServerIntegration.contribute]; they keep deciding where in their
 * environment each [part] lands (entry order is part of the plans), so the same variables appear in the same places.
 */
class GuestDisplayEnv(
    val part: Part,
    val target: Target,
    /** The X display number ([Part.ENDPOINT]). */
    val displayNumber: Int = 0,
    /** The folder holding the server's sockets ([Part.SOCKET_DIR]). */
    val socketDirectory: String = "",
    override val settings: SettingsView = NoSettingsContext.settings,
) : LaunchContext {
    enum class Part {
        /** `DISPLAY`. */
        ENDPOINT,

        /** The toolkit switches for a server of this kind (GTK, Qt, SDL) and the MIT-SHM switches. */
        TOOLKITS,

        /** `SKY_X11_DIR`: the runtime maps the guest's socket folder here. */
        SOCKET_DIR,
    }

    enum class Target { PROCESS, CHILD }

    /** Writes [name] to the environment this request targets (an override for [Part.SOCKET_DIR], as the planner did). */
    internal fun put(plan: LaunchPlanBuilder, name: String, value: String, override: Boolean = false) {
        when (target) {
            Target.PROCESS -> if (override) plan.overrideEnv(name, value) else plan.setEnv(name, value)
            Target.CHILD -> if (override) plan.overrideChildEnv(name, value) else plan.childEnvironmentView()[name] = value
        }
    }
}
