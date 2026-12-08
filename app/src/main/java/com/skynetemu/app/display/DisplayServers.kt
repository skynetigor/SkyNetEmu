package com.skynetemu.app.display

import android.content.Context
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.Writer
import com.winlator.cmod.core.EnvVars
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.display.Compositor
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
        val view = if (gles) XServerView(context, server) else {
            VulkanXServerView.loadNativeLibrary()
            VulkanXServerView(context, server)
        }
        presentSurfaces(server, RendererCompositor(view))
        return view
    }

    /**
     * Presents the server's windows to [compositor] through the contract: a passive observer of the existing window events (it runs
     * beside the renderer's own listener, which stays authoritative for drawing). Returns it so a caller can detach it.
     */
    fun presentSurfaces(server: XServer, compositor: Compositor): WindowSurfaceAdapter =
        WindowSurfaceAdapter(server.windowManager, compositor).also { it.attach() }
}

/**
 * The Linux path's guest reaches the X server through `DISPLAY` and its socket directory. The variables come from here; the Linux
 * planners call [contribute] with a [GuestDisplayEnv] at the place in their environment where each part belongs.
 */
object LinuxDisplayServerIntegration : DisplayServerIntegration {
    override fun contribute(context: LaunchContext, plan: LaunchPlanBuilder) {
        val request = context as? GuestDisplayEnv ?: return
        when (request.part) {
            GuestDisplayEnv.Part.ENDPOINT -> request.put(plan, "DISPLAY", ":" + request.displayNumber)
            GuestDisplayEnv.Part.TOOLKITS -> {
                // Toolkits and SDL talk to the app's X server.
                request.put(plan, "GDK_BACKEND", "x11")
                request.put(plan, "QT_QPA_PLATFORM", "xcb")
                request.put(plan, "SDL_VIDEODRIVER", "x11")
                // MIT-SHM needs the app's bionic SysV shim; a glibc client sends images through the socket instead.
                request.put(plan, "QT_X11_NO_MITSHM", "1")
                request.put(plan, "_X11_NO_MITSHM", "1")
            }
            GuestDisplayEnv.Part.SOCKET_DIR -> request.put(plan, "SKY_X11_DIR", request.socketDirectory, override = true)
        }
    }
}

/**
 * The Windows path keeps its own launch code (decision D25); it asks here only for the display variable (`DISPLAY=:0`), which
 * `GuestProgramLauncherComponent` writes at the place where it used to assign it.
 */
object LegacyDisplayServerIntegration : DisplayServerIntegration {
    override fun contribute(context: LaunchContext, plan: LaunchPlanBuilder) {
        val request = context as? GuestDisplayEnv ?: return
        if (request.part == GuestDisplayEnv.Part.ENDPOINT) request.put(plan, "DISPLAY", ":" + request.displayNumber)
    }
}

object DisplayServers {
    @JvmField
    val registry = DisplayServerRegistry(
        mapOf(
            ProgramRoutes.LINUX to listOf(DisplayServerDeclaration(X11DisplayServer, LinuxDisplayServerIntegration)),
            ProgramRoutes.WINDOWS to listOf(DisplayServerDeclaration(X11DisplayServer, LegacyDisplayServerIntegration)),
        )
    )

    /** The server a session on this path uses: the route's default (`x11`) until a path declares another. */
    /** The Linux path's integration of its X server: what the launch planners ask for the display variables. */
    @JvmStatic
    fun linuxIntegration(): DisplayServerIntegration =
        checkNotNull(registry.find(ProgramRoutes.LINUX, ProgramRoutes.X11)?.integration) { "the Linux path declares no X server integration" }

    /** Writes the Windows guest's display variables into [env] (a plain put per entry, in the order the integration produces them). */
    @JvmStatic
    fun contributeWindowsEnv(env: EnvVars) {
        val integration = checkNotNull(registry.find(ProgramRoutes.WINDOWS, ProgramRoutes.X11)?.integration) { "the Windows path declares no X server integration" }
        val plan = LaunchPlanBuilder()
        plan.asWriter(Writer(PluginId("display-windows-env"), LaunchPhase.ENVIRONMENT, 0)) {
            integration.contribute(GuestDisplayEnv(GuestDisplayEnv.Part.ENDPOINT, GuestDisplayEnv.Target.PROCESS), this)
        }
        for ((name, value) in plan.environmentSnapshot()) env.put(name, value)
    }

    @JvmStatic
    fun forSession(linuxSession: Boolean): X11DisplayServer {
        val path: PlatformId = if (linuxSession) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS
        return registry.require(path, ProgramRoutes.X11) as X11DisplayServer
    }
}
