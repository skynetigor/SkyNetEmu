package com.skynetemu.app.platform

import com.skynetemu.core.PlatformKeyBinding
import com.skynetemu.core.PlatformRegistry
import com.skynetemu.core.api.GamePlatform
import com.winlator.cmod.container.Container
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap

/** Registers the two platforms in the `PlatformRegistry` multibinding (the Hilt graph is not started yet, see [AppPlatforms]). */
@Module
@InstallIn(SingletonComponent::class)
object PlatformModules {
    @Provides @IntoMap @PlatformKeyBinding("linux")
    fun linux(): GamePlatform = LinuxPlatform()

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
        PlatformRegistry(mapOf("linux" to PlatformModules.linux(), "windows" to PlatformModules.windows()))
    }

    /** Which platform runs a container: today the container's kind decides (the router's per-program choice is not used yet). */
    @JvmStatic
    fun forContainer(container: Container): GamePlatform {
        val platforms = registry.platforms.values
        val wanted = if (container.isLinux) "linux" else "windows"
        return platforms.first { it.id.value == wanted }
    }
}
