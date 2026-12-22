package com.skynetemu.app.display

/** What a session does to fit its picture to the display: scale the game's own window, and (Windows only) stretch the whole screen to fill. */
data class ScalingPlan(
    /** The renderer maps the game's window, not the X screen, onto the view (`VulkanXServerView.setGameWindowZoom`). */
    val zoomGameWindow: Boolean,
    /** The legacy stretch-to-fill transform of the renderer (`toggleFullscreen`): it ignores the proportions. */
    val stretchToFill: Boolean,
)

/**
 * The one place that decides how a Linux or a Windows session scales its picture (pure: no Android types, so it is table-tested).
 *
 * The stored setting is the shortcut's `fullscreenStretched` (`0`, `1` or `2`) and, for a container, the bool `fullscreenStretched` plus the
 * extra `scaleGameWindow`. The renderer's default transform already fits the screen to the view with the proportions kept, so:
 *  - `2` (scale the game's window) is the only value that changes the picture on Linux; `0` and `1` draw the same fit;
 *  - on Windows `1` is the legacy stretch-to-fill, kept as it was, and `2` is the same window scale as on Linux.
 */
object DisplayScaling {
    const val FIT_OR_ORIGINAL = "0"
    const val FIT = "1"
    const val GAME_WINDOW = "2"

    /**
     * @param linux the session runs a Linux program
     * @param shortcutValue the shortcut's own `fullscreenStretched` as the session reads it: null when it has none to give (no shortcut, or
     *   a Linux shortcut that says nothing and whose profile says nothing); a Windows shortcut gives "" for a value that is not there, and
     *   that blocks the container's setting exactly as it always did
     * @param containerStretched the container's `fullscreenStretched` flag
     * @param containerScaleWindow the container's extra `scaleGameWindow` ("1" on, "0" off, "" not set)
     * @param steamDefault a Linux Steam container whose `scaleGameWindow` is not set: the window is scaled by default
     */
    @JvmStatic
    fun plan(
        linux: Boolean, shortcutValue: String?, hasContainer: Boolean,
        containerStretched: Boolean, containerScaleWindow: String, steamDefault: Boolean,
    ): ScalingPlan {
        var zoom = false
        var stretch = false
        if (shortcutValue != null) {
            zoom = shortcutValue == GAME_WINDOW
            stretch = shortcutValue == FIT
        } else if (hasContainer && (containerStretched || steamDefault)) {
            stretch = true
            zoom = containerScaleWindow == "1" || steamDefault
        }
        // Zooming the game's window already fills the view with the proportions kept: the stretch-to-fill would distort it. On Linux the
        // renderer's own fit is the "stretch" and nothing is toggled.
        return ScalingPlan(zoomGameWindow = zoom, stretchToFill = !linux && stretch && !zoom)
    }

    /** A shortcut value (`0`, `1` or `2`) as the container's two settings: the bool `fullscreenStretched` and the extra `scaleGameWindow`. */
    @JvmStatic
    fun containerFlagsFor(value: String): Pair<Boolean, String> = when (value) {
        GAME_WINDOW -> true to "1"
        FIT -> true to ""
        else -> false to ""
    }

    /**
     * Whether the window zoom is wanted while the game runs: an upscaler that is switched on has nothing to work on while a game's window sits
     * smaller than the screen, so it scales the window up; switched off, the window goes back to what the setting chose.
     */
    @JvmStatic
    fun windowZoomWanted(upscalerOn: Boolean, configured: Boolean): Boolean = upscalerOn || configured

    /** What a new shortcut starts with from its container's two settings (`0`, `1` or `2`). */
    @JvmStatic
    fun shortcutValueFor(containerStretched: Boolean, containerScaleWindow: String): String =
        if (containerStretched) (if (containerScaleWindow == "1") GAME_WINDOW else FIT) else FIT_OR_ORIGINAL
}
