package com.skynetemu.core

import com.skynetemu.core.api.GamePlatform
import com.skynetemu.core.api.PlatformKey
import dagger.MapKey
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dagger map key for a platform binding. It is one string, [PlatformKey.bindingKey] (`id` or `id:flavor`): a key with
 * two members would need AutoAnnotation, which does not work under KSP (found in the Gradle/Hilt spike).
 *
 * A platform module binds with `@Provides @IntoMap @PlatformKeyBinding("...") fun platform(): GamePlatform`.
 */
@MapKey
annotation class PlatformKeyBinding(val value: String)

/**
 * The platforms of the app, keyed by [PlatformKey], built from the injected multibinding. It never names a platform:
 * which ones exist is decided by the modules in the graph. Construction fails when a binding key does not match the
 * platform's own key (so keys, and therefore platforms, are unique).
 */
@Singleton
class PlatformRegistry @Inject constructor(
    // @JvmSuppressWildcards is required: Kotlin emits Map<K, ? extends V>, which Dagger does not match.
    bound: @JvmSuppressWildcards Map<String, GamePlatform>,
) {
    val platforms: Map<PlatformKey, GamePlatform>

    init {
        val map = LinkedHashMap<PlatformKey, GamePlatform>()
        for ((bindingKey, platform) in bound.toSortedMap()) {
            check(bindingKey == platform.key.bindingKey) {
                "platform binding '$bindingKey' does not match the platform's own key '${platform.key.bindingKey}'"
            }
            map[platform.key] = platform
        }
        platforms = map
    }

    fun find(key: PlatformKey): GamePlatform? = platforms[key]

    fun require(key: PlatformKey): GamePlatform = checkNotNull(platforms[key]) { "no platform registered for $key" }
}

/**
 * Declares the platform multibinding so the graph builds with no platform at all: the registry is empty by default and
 * each platform module adds its own entry. Installed in the singleton component.
 */
@Module
@InstallIn(SingletonComponent::class)
interface PlatformRegistryModule {
    @Multibinds
    fun platforms(): @JvmSuppressWildcards Map<String, GamePlatform>
}
