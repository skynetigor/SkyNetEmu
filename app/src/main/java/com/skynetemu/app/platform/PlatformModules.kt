package com.skynetemu.app.platform

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.PlatformKeyBinding
import com.skynetemu.core.PlatformRegistry
import com.skynetemu.core.api.GamePlatform
import com.skynetemu.core.api.PlatformKey
import com.winlator.cmod.container.Container
import com.winlator.cmod.SkyNetApplication
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import javax.inject.Singleton

/**
 * Registers the platforms (Linux, its Steam specialisation, legacy Windows) in the `PlatformRegistry` multibinding, and binds the Steam
 * services ([SteamContainers], [SteamShortcuts]) as singletons shared with the Steam platform.
 */
@Module
@InstallIn(SingletonComponent::class)
object PlatformModules {
    @Provides @IntoMap @PlatformKeyBinding("linux")
    fun linux(): GamePlatform = LinuxPlatform()

    /** The one set of Steam services: the platform below and any injected user get these same instances. */
    @Provides @Singleton
    fun steamContainers(): SteamContainers = SteamContainerService()

    @Provides @Singleton
    fun steamShortcuts(): SteamShortcuts = SteamShortcutService()

    @Provides @Singleton
    fun steamPlatform(containers: SteamContainers, shortcuts: SteamShortcuts): SteamLinuxPlatform = SteamLinuxPlatform(containers, shortcuts)

    @Provides @IntoMap @PlatformKeyBinding("linux:steam")
    fun steam(platform: SteamLinuxPlatform): GamePlatform = platform

    @Provides @IntoMap @PlatformKeyBinding("windows")
    fun windows(): GamePlatform = LegacyWindowsPlatform()
}

/** The way into the application graph for code that cannot be injected (Java call sites). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PlatformEntryPoint {
    fun platformRegistry(): PlatformRegistry
}

/**
 * The registry for code that cannot be injected: it asks the application component through [PlatformEntryPoint], so the graph is
 * only touched when something asks (a process other than the main one builds its component too, but never creates a binding unless it gets here).
 */
object AppPlatforms {
    @JvmStatic
    val registry: PlatformRegistry
        get() {
            val app = SkyNetApplication.instance ?: return jvmTestRegistry
            return EntryPointAccessors.fromApplication(app, PlatformEntryPoint::class.java).platformRegistry()
        }

    // Only for plain JVM unit tests, which run without an Application (so without the component): the same module, built directly.
    private val jvmTestRegistry: PlatformRegistry by lazy {
        PlatformRegistry(
            mapOf(
                "linux" to PlatformModules.linux(),
                "linux:steam" to PlatformModules.steam(
                    PlatformModules.steamPlatform(PlatformModules.steamContainers(), PlatformModules.steamShortcuts()),
                ),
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
