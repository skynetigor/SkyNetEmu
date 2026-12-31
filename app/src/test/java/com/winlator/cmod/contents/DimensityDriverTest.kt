package com.winlator.cmod.contents

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.skynetemu.app.launch.WrapperEnvironment
import com.skynetemu.app.launch.WrapperEnvironmentFacts
import com.winlator.cmod.contents.RendererDriverCatalog.Use
import com.winlator.cmod.core.DeviceInfo
import com.winlator.cmod.core.GpuDriverType
import com.winlator.cmod.core.GpuIdentity
import com.winlator.cmod.core.OpenGLDriverDefaults
import com.winlator.cmod.ui.settings.DriverOption
import com.winlator.cmod.ui.settings.loadAdrenoDriverOptions
import com.winlator.cmod.ui.settings.shownGraphicsDriver
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** Dimensity 8400, 8500 and 9500: PanVK builds are listed for people to choose, Auto stays on the phone's own driver. Uses the bundled catalog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DimensityDriverTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val danish = "PanVK DanishSalute v0.7.1 (Mali-G1)"
    private val zenith = "Mesa-PanVK-27.0.0-devel-521d5e60aa"
    private val vega = "VegaVK v1.4.5 (Universal CSF)"
    private val faux = "PanVK faux123 universal v2.0.0"
    private val jim = "PanVK Mali Bifrost and Valhall (kbase) (Mesa 27.0.0-devel-f434375)"

    /** The processor and GPU names are what these phones report. */
    private val phones = mapOf(
        ("MT6899" to "Mali-G720 MC7") to setOf(zenith, vega, faux, jim),
        ("MT6899" to "Mali-G720 MC8") to setOf(zenith, vega, faux, jim),
        ("MT6993" to "Mali-G1-Ultra MC12") to setOf(danish, zenith, vega, jim),
    )

    private fun phone(processor: String, renderer: String) {
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", processor)
        ReflectionHelpers.setStaticField(DeviceInfo::class.java, "cached", null)
        GpuIdentity::class.java.getDeclaredMethod("resetForTest").apply { isAccessible = true }.invoke(null)
        GpuIdentity.note(renderer)
    }

    private fun install(id: String, library: String) {
        val folder = File(context.filesDir, "contents/adrenotools/$id").apply { mkdirs() }
        File(folder, "meta.json").writeText("""{"name":"$id","driverVersion":"","libraryName":"$library"}""")
        File(folder, library).writeText("driver")
    }

    private fun listed(forRenderer: Boolean = false): List<DriverOption> = runBlocking {
        loadAdrenoDriverOptions(context, includeRemote = false, forRenderer = forRenderer)
    }.filter { it.id != "auto" && it.id != "system" && it.fit != DriverFit.NO }

    @After fun forget() = phone(Build.UNKNOWN, "")

    @Test
    fun thePhonesListTheirDriversWithoutTheNetworkAndAutoStaysOnTheirOwn() {
        for ((phone, drivers) in phones) {
            phone(phone.first, phone.second)
            assertFalse("$phone", RendererDriverCatalog.systemOnly(context))
            assertEquals("$phone", drivers, listed().map { it.id }.toSet())
            assertTrue("$phone", listed().all { it.note == "experimental, not tested by us" && it.remoteUrl != null })
            assertEquals("$phone screen", emptyList<DriverOption>(), listed(forRenderer = true))
            assertEquals("$phone", "Auto (System)", RendererDriverCatalog.autoLabel(context, "auto", Use.GAME))
            for (requested in listOf("auto", "System", "turnip26.2.0"))
                assertEquals("$phone $requested", "system", RendererDriverCatalog.resolve(context, requested, Use.GAME, null))
        }
    }

    @Test
    fun aChosenDriverIsUsedAndIsNotListedTwice() {
        phone("MT6899", "Mali-G720 MC7")
        install(vega, "libvulkan_panfrost.so")
        install("My build", "libvulkan_panfrost.so")
        assertEquals(vega, RendererDriverCatalog.resolve(context, vega, Use.GAME, null))
        assertEquals("My build", RendererDriverCatalog.resolve(context, "My build", Use.GAME, null))
        assertEquals("an installed one does not become Auto", "system", RendererDriverCatalog.resolve(context, "auto", Use.GAME, null))
        assertEquals(1, listed().count { it.id == vega })
    }

    @Test
    fun otherProcessorsAndGpusDoNotGetThem() {
        for ((processor, renderer) in listOf("MT6897" to "Mali-G615 MC6", "MT6878" to "Mali-G615 MC2", "Tensor G5" to "Mali-G720 MC7", "MT6899" to "Mali-G57 MC2")) {
            phone(processor, renderer)
            assertTrue(processor, RendererDriverCatalog.systemOnly(context))
        }
        val tags = RemoteDriverCatalog.withCatalog(context.also { phone("MT6993", "Mali-G1-Ultra MC12") }, emptyList()).first { it.name == danish }.tags()
        assertEquals(DriverTags(listOf("g1"), "mali"), tags)
        for (other in listOf("Mali-G720 MC7", "Adreno (TM) 840", "Samsung Xclipse 960"))
            assertEquals(other, DriverFit.NO, DriverCompatibility.fit(DriverCompatibility.gpuClass(other), tags, danish))
    }

    /** The Windows presets name freedreno; with it Proton ended before it showed a window on every Mali phone. */
    @Test
    fun theAdrenoOpenGlDriverIsForAdrenoOnly() {
        for ((renderer, driver) in listOf("Mali-G720 MC7" to "zink", "Samsung Xclipse 940" to "zink", "Adreno (TM) 840" to "freedreno")) {
            phone("MT6899", renderer)
            ReflectionHelpers.setStaticField(GpuDriverType::class.java, "cached", if (driver == "freedreno") GpuDriverType.TURNIP else null)
            assertEquals(renderer, driver, OpenGLDriverDefaults.forLaunch(context, "freedreno"))
            assertEquals(renderer, "zink", OpenGLDriverDefaults.forLaunch(context, "wrapper"))
            assertEquals(renderer, if (driver == "zink") "Wrapper" else "freedreno", shownGraphicsDriver(context, "freedreno", listOf("Wrapper")))
        }
        ReflectionHelpers.setStaticField(GpuDriverType::class.java, "cached", null)
    }

    /** Its author: single frames can flash in bright colours unless this is off. */
    @Test
    fun theFlashingFeatureIsOffForTheDriverThatHasIt() {
        phone("MT6993", "Mali-G1-Ultra MC12")
        fun env(driver: String) = WrapperEnvironment.entries(WrapperEnvironmentFacts(
            mapOf("bcnEmulation" to "auto"), "0", nativeBcn = RendererDriverCatalog.otherGpuEntry(context, driver)!!.nativeBcn,
            driverVariables = RendererDriverCatalog.otherGpuEntry(context, driver)!!.env))
        assertEquals("0", env(danish)["PANVK_VERTEX_AHEAD"])
        assertEquals("0", env(danish)["WRAPPER_EMULATE_BCN"])
        assertNull(env(zenith)["PANVK_VERTEX_AHEAD"])
        assertNull(RendererDriverCatalog.otherGpuEntry(context, "System"))
    }
}
