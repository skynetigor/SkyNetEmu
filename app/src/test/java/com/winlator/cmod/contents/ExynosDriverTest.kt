package com.winlator.cmod.contents

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.skynetemu.app.launch.WrapperEnvironment
import com.skynetemu.app.launch.WrapperEnvironmentFacts
import com.winlator.cmod.contents.RendererDriverCatalog.Use
import com.winlator.cmod.core.DeviceInfo
import com.winlator.cmod.core.GameDriverDefaults
import com.winlator.cmod.core.GpuIdentity
import com.winlator.cmod.core.OpenGLDriverDefaults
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

/** Exynos processors get a driver for games: RADV on their Xclipse GPUs, PanVK on their Mali ones. Other phones keep theirs. Uses the bundled catalog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExynosDriverTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val radv = "RADV Xclipse (Mesa 27.0.0-devel-1fb017b)"
    private val panvk = "PanVK Mali Bifrost and Valhall (kbase) (Mesa 27.0.0-devel-f434375)"

    private fun phone(processor: String, renderer: String) {
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", processor)
        ReflectionHelpers.setStaticField(DeviceInfo::class.java, "cached", null)
        gpu(renderer)
    }

    private fun gpu(renderer: String) {
        GpuIdentity::class.java.getDeclaredMethod("resetForTest").apply { isAccessible = true }.invoke(null)
        GpuIdentity.note(renderer)
    }

    private fun install(id: String, library: String) {
        val folder = File(context.filesDir, "contents/adrenotools/$id").apply { mkdirs() }
        File(folder, "meta.json").writeText("""{"name":"$id","driverVersion":"","libraryName":"$library"}""")
        File(folder, library).writeText("driver")
    }

    @After fun forget() = phone(Build.UNKNOWN, "")

    @Test
    fun everyXclipseIsMappedAndNoAdrenoOrMaliIs() {
        val entries = RendererDriverCatalog.load(context).filter { it.id == radv }
        fun mapped(renderer: String) = entries.count { it.matches(renderer, null, 34, Use.GAME) }
        for (model in listOf(920, 530, 940, 540, 550, 950, 960)) assertEquals("$model", 1, mapped("Samsung Xclipse $model"))
        for (other in listOf("Adreno (TM) 530", "Adreno (TM) 540", "Adreno (TM) 550", "Mali-G78", "Samsung Xclipse 970", "")) assertEquals(other, 0, mapped(other))
        assertFalse("Android 13", entries.any { it.matches("Samsung Xclipse 920", null, 33, Use.GAME) })
    }

    @Test
    fun autoIsRadvForTheGameAndThePhonesDriverForTheScreen() {
        gpu("Samsung Xclipse 940")
        assertFalse(RendererDriverCatalog.systemOnly(context))
        assertEquals("Auto ($radv)", RendererDriverCatalog.autoLabel(context, "auto", Use.GAME))
        assertEquals("Auto (System)", RendererDriverCatalog.autoLabel(context, "auto", Use.RENDERER))
        gpu("Mali-G720-Immortalis MC12")
        assertTrue(RendererDriverCatalog.systemOnly(context))
        assertEquals("Auto (System)", RendererDriverCatalog.autoLabel(context, "auto", Use.GAME))
    }

    @Test
    fun aLaunchNeverLoadsTurnipOnAnXclipse() {
        gpu("Samsung Xclipse 540")
        install(radv, "vulkan.radeon.so")
        install("My build", "libvulkan_radeon.so")
        assertEquals(radv, RendererDriverCatalog.resolve(context, "auto", Use.GAME, null))
        assertEquals("a Turnip build is replaced", radv, RendererDriverCatalog.resolve(context, "turnip26.2.0", Use.GAME, null))
        assertEquals("another RADV build is the user's choice", "My build", RendererDriverCatalog.resolve(context, "My build", Use.GAME, null))
        assertEquals("system", RendererDriverCatalog.resolve(context, "System", Use.GAME, null))
        assertEquals("system", RendererDriverCatalog.resolve(context, "auto", Use.RENDERER, null))
        assertFalse("auto is no Turnip here", OpenGLDriverDefaults.usesTurnip(context, "auto"))
        gpu("Mali-G78")
        assertEquals("system", RendererDriverCatalog.resolve(context, radv, Use.GAME, null))
    }

    /** The processor and GPU names are what phones reported to telemetry. */
    @Test
    fun everyExynosGetsTheDriverForItsGpu() {
        val expected = mapOf(
            ("s5e9965" to "Samsung Xclipse 960") to radv, ("s5e9955" to "Samsung Xclipse 950") to radv, ("s5e9945" to "Samsung Xclipse 940") to radv,
            ("s5e9925" to "Samsung Xclipse 920") to radv, ("s5e8855" to "Samsung Xclipse 540") to radv, ("s5e8845" to "Samsung Xclipse 530") to radv,
            ("s5e8835" to "Mali-G68") to panvk, ("s5e8825" to "Mali-G68") to panvk, ("s5e8535" to "Mali-G68") to panvk,
            ("Exynos 850" to "Mali-G52") to panvk, ("Exynos 9611" to "Mali-G72") to panvk, ("Exynos 990" to "Mali-G77") to panvk,
            ("Exynos 2100" to "Mali-G78") to panvk)
        for ((phone, driver) in expected) {
            phone(phone.first, phone.second)
            assertEquals("$phone", driver, RendererDriverCatalog.autoPick(context, Use.GAME))
            assertEquals("$phone screen", "system", RendererDriverCatalog.autoPick(context, Use.RENDERER))
            assertTrue("$phone is known", DeviceInfo.soc(context).run { family != null && matchesGpu(phone.second) })
        }
    }

    @Test
    fun theSameMaliInAnotherProcessorKeepsThePhonesDriver() {
        for ((processor, renderer) in listOf("MT6769" to "Mali-G52 MC2", "MT6877" to "Mali-G68 MC4", "Tensor" to "Mali-G78", "MT6789" to "Mali-G57 MC2")) {
            phone(processor, renderer)
            assertTrue(processor, RendererDriverCatalog.systemOnly(context))
            assertEquals(processor, "system", RendererDriverCatalog.resolve(context, "auto", Use.GAME, null))
        }
    }

    @Test
    fun aMaliTakesPanvkBuildsOnly() {
        phone("s5e8835", "Mali-G68")
        install(panvk, "libvulkan_panfrost.so")
        install("My build", "libvulkan_panfrost.so")
        install(radv, "vulkan.radeon.so")
        assertEquals("My build", RendererDriverCatalog.resolve(context, "My build", Use.GAME, null))
        assertEquals(panvk, RendererDriverCatalog.resolve(context, radv, Use.GAME, null))
        assertEquals(panvk, RendererDriverCatalog.resolve(context, "turnip26.2.0", Use.GAME, null))
        assertEquals("system", RendererDriverCatalog.resolve(context, "System", Use.GAME, null))
    }

    @Test
    fun theDriversOwnBcnAndItsBrokenRayTracingReachTheWrapper() {
        fun env(bcn: String) = WrapperEnvironment.entries(WrapperEnvironmentFacts(
            mapOf("bcnEmulation" to bcn, "blacklistedExtensions" to "VK_EXT_a"), "0", nativeBcn = true, disabledExtensions = listOf("VK_KHR_ray_query", "VK_EXT_a")))
        assertEquals("0", env("auto")["WRAPPER_EMULATE_BCN"])
        assertNull(env("auto")["ENABLE_BCN_COMPUTE"])
        assertEquals("an explicit choice stays", "2", env("full")["WRAPPER_EMULATE_BCN"])
        assertEquals("VK_EXT_a,VK_KHR_ray_query", env("auto")["WRAPPER_EXTENSION_BLACKLIST"])

        gpu("Samsung Xclipse 960")
        assertTrue(RendererDriverCatalog.otherGpuEntry(context)!!.run { nativeBcn && "VK_KHR_ray_tracing_pipeline" in disabledExtensions })
        gpu("Samsung Xclipse 940")
        assertEquals(emptyList<String>(), RendererDriverCatalog.otherGpuEntry(context)!!.disabledExtensions)
    }

    @Test
    fun theForcedSystemDriverMovesToAuto() {
        assertEquals("a=1;version=auto;b=", GameDriverDefaults.systemToAuto("a=1;version=System;b="))
        assertNull(GameDriverDefaults.systemToAuto("version=My build"))
        assertNull(GameDriverDefaults.systemToAuto(""))
    }

    @Test
    fun theListOffersAnXclipseItsOwnDriversOnly() {
        val xclipse = DriverCompatibility.gpuClass("Samsung Xclipse 540")
        val tags = DriverTags(listOf("540", "940"), "xclipse")
        assertEquals(DriverFit.FITS, DriverCompatibility.fit(xclipse, tags, radv))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(xclipse, DriverTags(listOf("940"), "xclipse"), "x"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(xclipse, null, "radv-xclipse-26.3"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(xclipse, null, "Turnip_v26.3.0-R6"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(DriverCompatibility.gpuClass("Adreno (TM) 540"), tags, radv))
    }
}
