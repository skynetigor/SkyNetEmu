package com.skynetemu.core.api.display

import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.Plugin
import com.skynetemu.core.api.features.Support

/** What a display server gives the session (6f). A closed list: the compositor and the input plugins ask for these, never for a protocol. */
enum class DisplayCapability { SURFACES, INPUT_DEVICES, CURSOR, CLIPBOARD, SIZE_NEGOTIATION, GUEST_ENDPOINT }

/**
 * The server side of a window system: it accepts guest clients, turns their windows into surfaces for the [Compositor] and
 * delivers input and clipboard. The contract is at surface and event granularity, never per protocol request (6f, rule 1), so
 * nothing here names a protocol. Implementations are compile-time modules (decision D18); the first one wraps the existing X server.
 */
interface DisplayServerPlugin : Plugin {
    /** Name shown to the user. */
    val label: String

    /** What this server gives a session. */
    val provides: Set<DisplayCapability>
}

/** How one path connects its guest to a display server (Wine's display driver, the Linux guest's environment). */
interface DisplayServerIntegration {
    fun support(context: LaunchContext): Support = Support.Supported

    /** Environment variables and mounts the guest needs to reach the server. */
    fun contribute(context: LaunchContext, plan: LaunchPlanBuilder) {}
}

/**
 * One line of a path's display server list: the server and the path's integration, or null when the path does not offer it
 * ([unsupportedReason] then says why). A path without a declaration cannot be routed to that server.
 */
data class DisplayServerDeclaration(
    val server: DisplayServerPlugin,
    val integration: DisplayServerIntegration?,
    val unsupportedReason: String = "",
) {
    val supported: Boolean get() = integration != null
}

/** Opaque id of a surface (a guest window) while a server is running. */
@JvmInline
value class SurfaceId(val value: Long)

/** What the compositor needs to know about a surface; no protocol fields. */
data class SurfaceInfo(
    val id: SurfaceId,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val visible: Boolean,
    val parent: SurfaceId? = null,
)

/** A handle to the pixels of a surface: where they live is the server's and the renderer's business (shared memory, GPU image). */
interface BufferHandle

/** Implemented by the compositor, called by the server: the surface stream (6f). */
interface SurfaceSink {
    fun surfaceCreated(info: SurfaceInfo)
    fun surfaceUpdated(id: SurfaceId, buffer: BufferHandle)
    fun surfaceMoved(info: SurfaceInfo)
    fun surfaceDestroyed(id: SurfaceId)
}

/**
 * The compositor contract: it takes surfaces from whatever server runs, composes them and presents through the renderer; upscalers,
 * the HUD and frame generation attach to it. Never names a protocol. Today the Java renderer views play this role without
 * implementing it; the seam is the contract the next slices move them behind.
 */
interface Compositor : SurfaceSink {
    /** The size of the area surfaces are composed into, in pixels. */
    fun setOutputSize(width: Int, height: Int)

    /** Ask for one more frame (a surface changed or an overlay did). */
    fun requestFrame()
}
