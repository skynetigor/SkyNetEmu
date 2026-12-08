package com.skynetemu.core.api

/** A context for planners whose steps carry their own facts (no settings are consulted). */
object NoSettingsContext : LaunchContext {
    override val settings: SettingsView = SettingsResolver(emptyList())
}
