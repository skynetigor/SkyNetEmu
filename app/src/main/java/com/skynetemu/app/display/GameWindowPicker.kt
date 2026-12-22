package com.skynetemu.app.display

/** A window as the picker sees it (a snapshot taken in one step, because the X server's thread changes the real list while it is walked). */
class PickWindow(
    val x: Int, val y: Int, val width: Int, val height: Int,
    /** Mapped, drawn on (not input-only). */
    val mapped: Boolean,
    /** A menu, a tooltip, and under Wine every window of its virtual desktop. */
    val overrideRedirect: Boolean,
    val name: String,
    val className: String,
    /** The children, only for a window that may be a Wine virtual desktop (the others are not walked). */
    val children: List<PickWindow> = emptyList(),
)

/**
 * Which window the renderer scales up for "Scale the game window" (the same rule on both platforms; pure, so it is table-tested).
 *
 * The biggest mapped window directly under the root that is not a menu or tooltip (override-redirect), is not a Steam client window and
 * does not cover the X screen already. When there is none and a Wine virtual desktop covers the screen (a windowed Wine game: Wine keeps
 * the desktop at the screen's size and the game's window sits inside it), the biggest mapped window inside that desktop that is not the
 * taskbar and does not cover the desktop. A Wine game that is fullscreen needs nothing here: Wine shrinks its desktop window to the game's
 * mode, so the desktop is already a window smaller than the screen and the first rule picks it.
 *
 * @return x, y, width, height in X screen pixels, or null when the screen is shown as it is
 */
object GameWindowPicker {
    private const val MIN_SIZE = 100
    private const val WINE_DESKTOP_CLASS = "explorer.exe"

    @JvmStatic
    fun pick(rootChildren: List<PickWindow>, screenW: Int, screenH: Int): IntArray? {
        var best: PickWindow? = null
        for (child in rootChildren) {
            if (!child.mapped || child.overrideRedirect) continue
            if (child.width < MIN_SIZE || child.height < MIN_SIZE) continue
            // The Steam client's own windows (its update and login windows) are not the game: they stay as they are.
            if (child.name == "Steam" || child.name.startsWith("Steam - ") || child.name.startsWith("Steam Big Picture")) continue
            if (child.width >= screenW && child.height >= screenH) continue
            if (best == null || child.width.toLong() * child.height >= best.width.toLong() * best.height) best = child
        }
        if (best != null) return intArrayOf(best.x, best.y, best.width, best.height)
        return pickInsideWineDesktop(rootChildren, screenW, screenH)
    }

    private fun pickInsideWineDesktop(rootChildren: List<PickWindow>, screenW: Int, screenH: Int): IntArray? {
        val desktop = rootChildren.firstOrNull {
            it.mapped && it.className == WINE_DESKTOP_CLASS && it.width >= screenW && it.height >= screenH
        } ?: return null
        var best: PickWindow? = null
        for (child in desktop.children) {
            if (!child.mapped) continue
            if (child.width < MIN_SIZE || child.height < MIN_SIZE) continue
            // The taskbar is Wine's own; a window as big as the desktop has nothing to scale.
            if (child.className == WINE_DESKTOP_CLASS) continue
            if (child.width >= desktop.width && child.height >= desktop.height) continue
            if (best == null || child.width.toLong() * child.height >= best.width.toLong() * best.height) best = child
        }
        return best?.let { intArrayOf(desktop.x + it.x, desktop.y + it.y, it.width, it.height) }
    }
}
