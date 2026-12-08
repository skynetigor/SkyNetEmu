package com.skynetemu.app.platform

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.DisplayProtocol
import com.skynetemu.core.api.EmulatorKind
import com.skynetemu.core.api.GameLauncher
import com.skynetemu.core.api.GamePlatform
import com.skynetemu.core.api.PlatformId

/**
 * The Windows path as it is (decision D25): it only delegates to the existing launch code through the host. It exists so the router
 * and the registry see two platforms and Windows can later move onto the new pipeline without changing the callers.
 */
class LegacyWindowsPlatform : GamePlatform {
    override val id: PlatformId get() = ProgramRoutes.WINDOWS
    override val emulatorKinds: Set<EmulatorKind> get() = setOf(EmulatorKind.NONE, EmulatorKind.BOX64, EmulatorKind.FEX)
    override val displayProtocols: Set<DisplayProtocol> get() = setOf(DisplayProtocol.X11)

    override fun launcher(): GameLauncher = GameLauncher { host -> host.asPlatformHost().startWindowsEnvironment() }
}
