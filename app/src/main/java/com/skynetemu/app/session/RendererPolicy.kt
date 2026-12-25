package com.skynetemu.app.session

/**
 * Which renderer a session may use. A Linux session draws with the Vulkan renderer, which imports the game's frames as dma-bufs; DisplayX
 * is not a choice there (checked on the tablet 2026-12-25: a native Linux game on the DisplayX renderer makes Android's SurfaceFlinger abort
 * and the whole userspace restarts) and the EGL renderer is only the software output's. Stored values for them (`useDisplayX`,
 * `rendererNative`) are ignored on Linux, so an old or copied shortcut cannot start one.
 */
object RendererPolicy {
    /** DisplayX is a Windows renderer: [stored] is the shortcut's or container's value. */
    @JvmStatic
    fun displayX(linuxSession: Boolean, stored: Boolean): Boolean = !linuxSession && stored

    /** The EGL renderer: a Linux session uses it only for the software output; a Windows session as stored. DisplayX is never EGL. */
    @JvmStatic
    fun egl(linuxSession: Boolean, linuxNativeOutput: Boolean, displayX: Boolean, storedNative: Boolean): Boolean {
        if (displayX) return false
        if (linuxSession) return !linuxNativeOutput
        return storedNative
    }
}
