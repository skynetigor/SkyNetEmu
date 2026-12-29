package com.winlator.cmod.contents

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.cmod.ui.settings.linuxGameAutoDriver
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutoDriverLabelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun entry(id: String, gpu: String, priority: Int, dmaBuf: Boolean) =
        """{"platform":"android","id":"$id","url":"https://example.com/$id.zip","sha256":"${"a".repeat(64)}","gpus":["$gpu"],"priority":$priority,"dmaBufImport":$dmaBuf}"""

    private val catalog = RendererDriverCatalog.parse(
        """{"schema":1,"drivers":[${entry("low", "840", 1, true)},${entry("fast", "840", 100, false)},${entry("mid", "840", 50, true)}]}""")

    private fun pick(gpu: String, use: RendererDriverCatalog.Use, installed: Map<String, String> = emptyMap()) =
        RendererDriverCatalog.pick(catalog, "Adreno (TM) $gpu", null, 34, use) { installed[it.id].orEmpty() }

    @Test
    fun theBestMatchIsPickedEvenWhenOnlyALowerOneIsInstalled() {
        assertEquals("fast", pick("840", RendererDriverCatalog.Use.GAME, mapOf("low" to "low")))
        assertEquals("mid", pick("840", RendererDriverCatalog.Use.NATIVE_RENDERER))
        assertEquals("an installed copy is named by its own id", "my-mid", pick("840", RendererDriverCatalog.Use.NATIVE_RENDERER, mapOf("mid" to "my-mid")))
    }

    @Test
    fun aGpuWithoutAnEntryUsesTheSystemDriverUnlessDmaBufsAreNeeded() {
        assertEquals("system", pick("750", RendererDriverCatalog.Use.GAME))
        assertEquals("", pick("750", RendererDriverCatalog.Use.NATIVE_RENDERER))
    }

    @Test
    fun theLabelNamesTheDriver() {
        val folder = File(context.filesDir, "contents/adrenotools/v863").apply { mkdirs() }
        File(folder, "meta.json").writeText("""{"name":"v863.1","driverVersion":"Vulkan 1.3"}""")
        assertEquals("Auto (v863.1)", RendererDriverCatalog.autoLabel(context, "v863", RendererDriverCatalog.Use.NATIVE_RENDERER))
        assertEquals("Auto (not-installed)", RendererDriverCatalog.autoLabel(context, "not-installed", RendererDriverCatalog.Use.NATIVE_RENDERER))
        assertEquals("Auto (System)", RendererDriverCatalog.autoLabel(context, "System", RendererDriverCatalog.Use.NATIVE_RENDERER))
        assertEquals("Auto", RendererDriverCatalog.autoLabel(context, "", RendererDriverCatalog.Use.NATIVE_RENDERER))
    }

    @Test
    fun aLinuxGameWithoutAContainerDriverInheritsTheRenderers() {
        assertEquals("own", linuxGameAutoDriver("own", true, "other", true))
        assertEquals("system", linuxGameAutoDriver("System", false, "other", true))
        assertEquals("other", linuxGameAutoDriver("", false, "other", true))
        assertEquals("other", linuxGameAutoDriver("auto", false, "other", true))
        assertEquals("a removed driver is not loaded", "other", linuxGameAutoDriver("removed", false, "other", true))
        assertEquals("auto", linuxGameAutoDriver("", false, "", true))
        assertEquals("", linuxGameAutoDriver("", false, "other", false))
    }
}
