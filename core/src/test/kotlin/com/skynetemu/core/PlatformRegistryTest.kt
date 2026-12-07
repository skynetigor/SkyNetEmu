package com.skynetemu.core

import com.skynetemu.core.api.GamePlatform
import com.skynetemu.core.api.PlatformFlavor
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PlatformKey
import dagger.Component
import dagger.Module
import dagger.Provides
import dagger.multibindings.IntoMap
import javax.inject.Singleton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Fakes live in test sources only: :core never names a real platform.
class FakeAlphaPlatform : GamePlatform {
    override val id = PlatformId("fake-a")
}

class FakeBetaManagedPlatform : GamePlatform {
    override val id = PlatformId("fake-b")
    override val flavor = PlatformFlavor("managed")
}

// Hilt @Module classes are plain Dagger modules, so a plain component proves the graph on the JVM without Robolectric.
@Module
object FakeAlphaModule {
    @Provides @IntoMap @PlatformKeyBinding("fake-a")
    fun platform(): GamePlatform = FakeAlphaPlatform()
}

@Module
object FakeBetaModule {
    @Provides @IntoMap @PlatformKeyBinding("fake-b:managed")
    fun platform(): GamePlatform = FakeBetaManagedPlatform()
}

@Module
object MismatchedModule {
    @Provides @IntoMap @PlatformKeyBinding("wrong-key")
    fun platform(): GamePlatform = FakeAlphaPlatform()
}

@Singleton
@Component(modules = [PlatformRegistryModule::class, FakeAlphaModule::class, FakeBetaModule::class])
interface TwoPlatformsComponent {
    fun registry(): PlatformRegistry
}

@Singleton
@Component(modules = [PlatformRegistryModule::class])
interface NoPlatformsComponent {
    fun registry(): PlatformRegistry
}

@Singleton
@Component(modules = [PlatformRegistryModule::class, MismatchedModule::class])
interface MismatchedComponent {
    fun registry(): PlatformRegistry
}

class PlatformRegistryTest {
    private val alpha = PlatformKey(PlatformId("fake-a"))
    private val betaManaged = PlatformKey(PlatformId("fake-b"), PlatformFlavor("managed"))

    @Test
    fun twoModulesFillTheMapAndTheRegistryExposesItByPlatformKey() {
        val registry = DaggerTwoPlatformsComponent.create().registry()
        assertEquals(setOf(alpha, betaManaged), registry.platforms.keys)
        assertTrue(registry.find(alpha) is FakeAlphaPlatform)
        assertTrue(registry.find(betaManaged) is FakeBetaManagedPlatform)
        assertNull(registry.find(PlatformKey(PlatformId("fake-b"))))
        assertNull(registry.find(PlatformKey(PlatformId("fake-c"))))
    }

    @Test
    fun registryIsASingleton() {
        val component = DaggerTwoPlatformsComponent.create()
        assertSame(component.registry(), component.registry())
    }

    @Test
    fun theGraphBuildsWithNoPlatformAndTheRegistryIsEmpty() {
        val registry = DaggerNoPlatformsComponent.create().registry()
        assertTrue(registry.platforms.isEmpty())
        assertNull(registry.find(alpha))
    }

    @Test
    fun requireNamesTheMissingKey() {
        val registry = DaggerNoPlatformsComponent.create().registry()
        val e = assertThrows(IllegalStateException::class.java) { registry.require(alpha) }
        assertTrue(e.message!!.contains("fake-a"))
    }

    @Test
    fun aBindingKeyThatDoesNotMatchThePlatformFails() {
        val e = assertThrows(IllegalStateException::class.java) { DaggerMismatchedComponent.create().registry() }
        assertTrue(e.message!!.contains("wrong-key"))
    }

    @Test
    fun directConstructionChecksTheKeyToo() {
        // A duplicate platform cannot reach the registry: map keys are unique and must equal the platform's own key.
        val e = assertThrows(IllegalStateException::class.java) {
            PlatformRegistry(mapOf("fake-a:default" to FakeAlphaPlatform()))
        }
        assertTrue(e.message!!.contains("fake-a:default"))
    }
}
