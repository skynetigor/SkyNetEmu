package com.skynetemu.app.platform

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.DisplayProtocol
import com.skynetemu.core.api.EmulatorKind
import com.skynetemu.core.api.GameLauncher
import com.skynetemu.core.api.GamePlatform
import com.skynetemu.core.api.LaunchHost
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.routing.DeviceFacts
import com.skynetemu.core.api.routing.ProgramRef
import com.skynetemu.core.api.routing.ProgramRouter
import com.skynetemu.core.api.routing.RouteDecision
import com.skynetemu.core.api.routing.RouteHint
import com.winlator.cmod.linux.LinuxRuntimeSelector

/**
 * The Linux path. Routing questions go to the program router, the session choice to [LinuxRuntimeSelector], and the launch is built
 * by the existing Linux code (`LinuxSession`, the planners) through the host. Subclassed later by the managed-library flavor.
 */
open class LinuxPlatform(private val router: ProgramRouter = ProgramRoutes.router()) : GamePlatform {
    override val id: PlatformId get() = ProgramRoutes.LINUX
    override val emulatorKinds: Set<EmulatorKind> get() = setOf(EmulatorKind.NONE, EmulatorKind.BOX64, EmulatorKind.FEX, EmulatorKind.CROSS86)
    override val displayProtocols: Set<DisplayProtocol> get() = setOf(DisplayProtocol.X11)

    /** The route the router gives a probed program (not used by the launch path yet: today the container decides). */
    fun route(program: ProgramRef, device: DeviceFacts = DeviceFacts(), hint: RouteHint? = null): RouteDecision =
        router.route(program, device, hint)

    /** The session choice for the given facts, made by the existing selector. */
    fun selectRuntime(input: LinuxRuntimeSelector.Input): LinuxRuntimeSelector.RuntimeChoice = LinuxRuntimeSelector.select(input)

    override fun launcher(): GameLauncher = GameLauncher { host -> host.asPlatformHost().startLinuxEnvironment() }
}

internal fun LaunchHost.asPlatformHost(): PlatformLaunchHost =
    this as? PlatformLaunchHost ?: throw IllegalArgumentException("launch host ${javaClass.name} is not a PlatformLaunchHost")
