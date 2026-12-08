package com.skynetemu.app.display

import android.content.Context
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.display.DisplayCapability
import com.skynetemu.core.api.display.DisplayServerDeclaration
import com.skynetemu.core.api.display.DisplayServerIntegration
import com.skynetemu.core.api.display.DisplayServerPlugin
import com.skynetemu.core.display.DisplayServerRegistry
import com.winlator.cmod.core.KeyValueSet
import com.winlator.cmod.widget.VulkanXServerView
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.widget.XServerView
import com.winlator.cmod.xconnector.UnixSocketConfig
import com.winlator.cmod.xenvironment.components.XServerComponent
import com.winlator.cmod.xserver.ScreenInfo
import com.winlator.cmod.xserver.XServer

/**
 * The X server as a display server plugin (id `x11`, the route's default). It wraps the existing classes: the Java `XServer`, its
 * socket component and the two renderer views stay where they are; this is the one place that creates them, so the activity asks
 * the registry instead of naming them. Nothing here changes what is created or when.
 */
object X11DisplayServer : DisplayServerPlugin {
    override val id = PluginId("x11")
    override val kind get() = PluginKind.DISPLAY_SERVER
    override val label get() = "X11"
    override val provides = setOf(
        DisplayCapability.SURFACES, DisplayCapability.INPUT_DEVICES, DisplayCapability.CURSOR,
        DisplayCapability.CLIPBOARD, DisplayCapability.SIZE_NEGOTIATION, DisplayCapability.GUEST_ENDPOINT,
    )

    override fun extensions(): List<Extension> = emptyList()

    /** The server for one session. [rendererName] is the drawable backend name the server was started with ("egl" or "displayx"). */
    fun createServer(screen: ScreenInfo, rendererName: String, config: KeyValueSet): XServer = XServer(screen, rendererName, config)

    /** The component that listens on the guest socket and serves [server]. */
    fun createConnector(server: XServer, socket: UnixSocketConfig): XServerComponent = XServerComponent(server, socket)

    /**
     * The renderer view for [server]: the GLES view when [gles] (EGL or DisplayX output), otherwise the Vulkan view (its native library
     * is loaded first). The caller keeps the Vulkan-only setup (refresh rate, driver requirements).
     */
    fun createRenderer(context: Context, server: XServer, gles: Boolean): XServerRendererView {
        if (gles) return XServerView(context, server)
        VulkanXServerView.loadNativeLibrary()
        return VulkanXServerView(context, server)
    }
}

/** The Linux path's guest reaches the server through its socket directory; the environment is still produced by the Linux launch code. */
object LinuxDisplayServerIntegration : DisplayServerIntegration

/** The Windows path keeps its own code (decision D25); this only lists that it uses the X server. */
object LegacyDisplayServerIntegration : DisplayServerIntegration

object DisplayServers {
    @JvmField
    val registry = DisplayServerRegistry(
        mapOf(
            ProgramRoutes.LINUX to listOf(DisplayServerDeclaration(X11DisplayServer, LinuxDisplayServerIntegration)),
            ProgramRoutes.WINDOWS to listOf(DisplayServerDeclaration(X11DisplayServer, LegacyDisplayServerIntegration)),
        )
    )

    /** The server a session on this path uses: the route's default (`x11`) until a path declares another. */
    @JvmStatic
    fun forSession(linuxSession: Boolean): X11DisplayServer {
        val path: PlatformId = if (linuxSession) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS
        return registry.require(path, ProgramRoutes.X11) as X11DisplayServer
    }
}
