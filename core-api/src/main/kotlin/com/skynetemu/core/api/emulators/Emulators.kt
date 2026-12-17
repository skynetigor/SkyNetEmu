package com.skynetemu.core.api.emulators

import com.skynetemu.core.api.EmulatorKind
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.Plugin
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.features.SessionHandle
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.api.routing.EmulatorId

/** The instruction sets of programs an emulator can run. */
enum class GuestIsa { X86, X86_64 }

/**
 * A CPU emulator: it runs programs built for another instruction set on the device. Its [id] is the stable persisted id of the
 * plugin; [emulatorId] is the id the routing rules and the containers use (the same text today).
 */
interface EmulatorPlugin : Plugin {
    override val kind: PluginKind get() = PluginKind.EMULATOR

    val emulatorId: EmulatorId

    /** The category, for code that must tell the families apart. */
    val emulatorKind: EmulatorKind

    /** The instruction sets of the programs it can run. */
    val guestIsas: Set<GuestIsa>

    /** The emulator's own typed settings (shorthand for its default settings section). */
    val settings: SettingsSchema

    /** Setting name (in [settings]) to the shortcut or container extra it is persisted under today. */
    val legacyExtras: Map<String, String> get() = emptyMap()
}

/** What a path implements to run an emulator, or declares it cannot (see [EmulatorDeclaration]). */
interface EmulatorIntegration<E : EmulatorPlugin> {
    fun support(context: LaunchContext): Support = Support.Supported

    /** Command, environment and files the emulator needs on this path. Not called by launch code yet: the planners still do the work. */
    fun contribute(context: LaunchContext, plan: LaunchPlanBuilder) {}

    /** Runtime hooks at session start. Not called yet. */
    fun attach(session: SessionHandle) {}
}

/** One line of a path's emulator list: the emulator and the path's integration, or null when the path does not offer it. */
data class EmulatorDeclaration(
    val emulator: EmulatorPlugin,
    val integration: EmulatorIntegration<*>?,
    val unsupportedReason: String = "",
) {
    val supported: Boolean get() = integration != null
}

/**
 * A way a program's Vulkan calls reach the phone's GPU driver when the program cannot load that driver itself (it is built for another
 * instruction set and another C library). The driver plugin says what it [provides]; an emulator that [Plugin.requires] a capability
 * needs a declared driver that provides it.
 */
interface GraphicsDriverPlugin : Plugin {
    override val kind: PluginKind get() = PluginKind.GRAPHICS_DRIVER

    /** The capabilities this driver gives to the programs that use it. */
    val provides: Set<com.skynetemu.core.api.Requirement>
}
