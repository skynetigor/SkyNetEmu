package com.skynetemu.app.session

import com.winlator.cmod.widget.WinlatorHUD

/**
 * The HUD view and the frame-rating window bookkeeping that the X server's window listeners (in the activity's onCreate)
 * and the sidebar HUD presenter both read and write. Plain fields, as they were in the activity: no locking was there either.
 */
class HudState {
    /** The Modern HUD view; null until the user (or the saved mode) turns the HUD on. */
    @JvmField var modernHud: WinlatorHUD? = null
    /** The window whose frames feed the HUD, or -1. */
    @JvmField var frameRatingWindowId: Int = -1
    /** The window that renders the game (the Mesa driver properties were seen on it), or -1. */
    @JvmField var activeRendererWindowId: Int = -1
    @JvmField var lastRendererName: String? = null
}
