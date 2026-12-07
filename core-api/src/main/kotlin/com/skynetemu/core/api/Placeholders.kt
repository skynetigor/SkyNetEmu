package com.skynetemu.core.api

// Minimal placeholders for types the plan names but later phases define. They are deliberately small so the Extension
// contract compiles and is testable now; widening one is a source-compatible change inside this module.

/** A custom UI built from design-system components (6e). The generated section is the default; nothing yet. */
interface UiContribution

/** Session events a plugin can hook (7 of 6c: session boundaries only, never per frame). */
enum class SessionEvent { STARTED, FRAME_STATS, EXITED }

fun interface SessionHandler {
    fun onEvent(event: SessionEvent)
}

/** Outcome of a preflight check. */
sealed interface PreflightResult {
    object Pass : PreflightResult
    data class Warn(val message: String) : PreflightResult
    data class Block(val message: String) : PreflightResult
}

/** A check run before launch (for example "needs a payload marker"). */
fun interface PreflightCheck {
    fun check(context: LaunchContext): PreflightResult
}

/** Fields a plugin adds to telemetry and crash reports. */
fun interface DiagnosticsProbe {
    fun fields(): Map<String, String>
}

/** The native files (shims, layers, helpers) a plugin loads, by asset name (3.6). */
data class NativeAssetSet(val names: Set<String>)

/** A menu entry handler (6d). */
fun interface ActionHandler {
    fun run()
}

/** A named folder a plugin exposes, by key (6d). */
@JvmInline
value class LocationRef(val key: String)

enum class SetupPhase { FIRST_RUN, INSTALL }

fun interface SetupAction {
    fun run()
}
