package com.skynetemu.app.platform

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.PlatformKeyBinding
import com.skynetemu.core.PlatformRegistry
import com.skynetemu.core.api.GamePlatform
import com.skynetemu.core.api.PlatformKey
import com.winlator.cmod.container.Container
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap

/**
 * Registers the platforms (Linux, its Steam specialisation, legacy Windows) in the `PlatformRegistry` multibinding (the Hilt graph
 * is not started yet, see [AppPlatforms]).
 */
@Module
@InstallIn(SingletonComponent::class)
object PlatformModules {
    @Provides @IntoMap @PlatformKeyBinding("linux")
    fun linux(): GamePlatform = LinuxPlatform()

    @Provides @IntoMap @PlatformKeyBinding("linux:steam")
    fun steam(): GamePlatform = SteamLinuxPlatform()

    @Provides @IntoMap @PlatformKeyBinding("windows")
    fun windows(): GamePlatform = LegacyWindowsPlatform()
}

/**
 * The registry for code that cannot be injected. The application component is not generated yet (no `@HiltAndroidApp`, phase 1
 * decision), so this builds the same registry from the same module by hand; when the component exists, callers switch to the
 * injected `PlatformRegistry` and this object goes away.
 */
object AppPlatforms {
    @JvmStatic
    val registry: PlatformRegistry by lazy {
        PlatformRegistry(
            mapOf(
                "linux" to PlatformModules.linux(),
                "linux:steam" to PlatformModules.steam(),
                "windows" to PlatformModules.windows(),
            ),
        )
    }

    /** Which platform runs a container: today the container's kind decides (the router's per-program choice is not used yet). */
    @JvmStatic
    fun forContainer(container: Container): GamePlatform =
        registry.require(PlatformKey(if (container.isLinux) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS))

    /** The platform of a session: a Steam program of a Linux container runs on the Steam flavor, everything else as [forContainer]. */
    @JvmStatic
    fun forProgram(container: Container, path: String?): GamePlatform {
        val steam = steam()
        return if (container.isLinux && steam.owns(path)) steam else forContainer(container)
    }

    /** The Steam specialisation, for the program-address questions that do not depend on a container. */
    @JvmStatic
    fun steam(): SteamLinuxPlatform =
        registry.require(PlatformKey(ProgramRoutes.LINUX, SteamLinuxPlatform.FLAVOR)) as SteamLinuxPlatform
}
