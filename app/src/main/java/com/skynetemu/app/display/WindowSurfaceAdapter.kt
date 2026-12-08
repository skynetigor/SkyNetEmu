package com.skynetemu.app.display

import android.util.Log
import com.skynetemu.core.api.display.BufferHandle
import com.skynetemu.core.api.display.Compositor
import com.skynetemu.core.api.display.SurfaceId
import com.skynetemu.core.api.display.SurfaceInfo
import com.skynetemu.core.api.display.SurfaceSink
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.xserver.Drawable
import com.winlator.cmod.xserver.Window
import com.winlator.cmod.xserver.WindowManager

/** The pixels of one X window: the X server's drawable (shared memory or a GPU image). The renderer reads it where it always did. */
class DrawableBuffer(val drawable: Drawable) : BufferHandle

/**
 * Observes the X server's window events and presents them to a [SurfaceSink] as surfaces: a window is created, mapped (visible),
 * moved or resized, drawn into (damage) and destroyed. It only reads; it never writes to the server and never throws into it, so
 * the renderer's own listener stays the authority for what is drawn and when. Window events come from the server's threads.
 */
class WindowSurfaceAdapter(private val windows: WindowManager, private val sink: SurfaceSink) : WindowManager.OnWindowModificationListener {
    fun attach() = windows.addOnWindowModificationListener(this)

    fun detach() = windows.removeOnWindowModificationListener(this)

    override fun onCreateWindow(window: Window, parent: Window?) = observe { sink.surfaceCreated(info(window, parent)) }

    override fun onMapWindow(window: Window) = observe { sink.surfaceMoved(info(window, window.parent)) }

    override fun onUnmapWindow(window: Window) = observe { sink.surfaceMoved(info(window, window.parent)) }

    override fun onUpdateWindowGeometry(window: Window, resized: Boolean) = observe { sink.surfaceMoved(info(window, window.parent)) }

    override fun onReparentWindow(window: Window, newParent: Window?, x: Short, y: Short) = observe { sink.surfaceMoved(info(window, newParent)) }

    override fun onUpdateWindowContent(window: Window) = observe { window.content?.let { sink.surfaceUpdated(SurfaceId(window.id.toLong()), DrawableBuffer(it)) } }

    override fun onUpdateWindowContentDirect(window: Window, drawable: Drawable) = observe { sink.surfaceUpdated(SurfaceId(window.id.toLong()), DrawableBuffer(drawable)) }

    override fun onDestroyWindow(window: Window) = observe { sink.surfaceDestroyed(SurfaceId(window.id.toLong())) }

    private fun info(window: Window, parent: Window?) = SurfaceInfo(
        SurfaceId(window.id.toLong()), window.x.toInt(), window.y.toInt(), window.width.toInt(), window.height.toInt(),
        window.attributes.isMapped, parent?.let { SurfaceId(it.id.toLong()) },
    )

    private inline fun observe(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w("WindowSurfaceAdapter", "surface observer failed", t)
        }
    }
}

/**
 * The renderer view as the [Compositor]. The view already draws from its own window listener and stays authoritative: surface events
 * are accepted and not acted on (the view has them already). [requestFrame] is the view's own redraw request; [setOutputSize] only
 * records the size, because the view's surface owns it.
 */
class RendererCompositor(private val view: XServerRendererView) : Compositor {
    @Volatile
    var outputWidth: Int = 0
        private set

    @Volatile
    var outputHeight: Int = 0
        private set

    override fun surfaceCreated(info: SurfaceInfo) {}
    override fun surfaceUpdated(id: SurfaceId, buffer: BufferHandle) {}
    override fun surfaceMoved(info: SurfaceInfo) {}
    override fun surfaceDestroyed(id: SurfaceId) {}

    override fun setOutputSize(width: Int, height: Int) {
        outputWidth = width
        outputHeight = height
    }

    override fun requestFrame() = view.requestRender()
}
